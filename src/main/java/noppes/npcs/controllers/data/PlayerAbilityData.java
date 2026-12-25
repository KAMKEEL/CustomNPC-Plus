package noppes.npcs.controllers.data;

import kamkeel.npcs.controllers.AbilityController;
import kamkeel.npcs.controllers.sync.handlers.PlayerAbilitySyncHelper;
import kamkeel.npcs.controllers.data.ability.Ability;
import kamkeel.npcs.controllers.data.ability.enums.AbilityPhase;
import kamkeel.npcs.controllers.data.ability.data.ChainedAbility;
import kamkeel.npcs.controllers.data.ability.data.IAbilityAction;
import kamkeel.npcs.controllers.data.ability.data.entry.AbilityToggleEntry;
import kamkeel.npcs.controllers.data.telegraph.TelegraphInstance;
import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.packets.data.UpdateAnimationsPacket;
import kamkeel.npcs.network.packets.data.ability.AbilityCooldownSyncPacket;
import kamkeel.npcs.network.packets.data.ability.PlayerAbilityStatePacket;
import kamkeel.npcs.network.packets.data.ability.PlayerAbilitySyncPacket;
import kamkeel.npcs.network.packets.data.telegraph.TelegraphRemovePacket;
import kamkeel.npcs.network.packets.data.telegraph.TelegraphSpawnPacket;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.DamageSource;
import noppes.npcs.AbstractDataAbilities;
import noppes.npcs.EventHooks;
import noppes.npcs.LogWriter;
import noppes.npcs.api.ability.IPlayerAbilityData;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Manages player ability data - unlocked abilities, selection, cooldowns, and execution.
 * Players reference abilities by key (built-in keys or preset names), never customized copies.
 * Extends AbstractDataAbilities for shared ability lifecycle logic.
 * <p>
 * Key differences from NPC DataAbilities:
 * - Universal cooldown (shared across all abilities)
 * - Player manually selects ability (no weighted random)
 * - Conditions requiring a target are skipped
 * - Uses ability's base cooldownTicks only
 */
public class PlayerAbilityData extends AbstractDataAbilities implements IPlayerAbilityData {

    private final PlayerData playerData;

    // ═══════════════════════════════════════════════════════════════════
    // CONFIGURATION (saved to NBT)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * List of unlocked ability keys (preset names or built-in keys).
     * Order matters - determines selection index.
     */
    private List<String> unlockedAbilities = new ArrayList<>();

    /**
     * Currently selected ability index in the unlocked list.
     */
    private int selectedIndex = 0;

    /**
     * Tracks whether the current animation was started by an ability.
     * Persisted to NBT so orphaned ability animations can be detected and
     * cleared on login (ability state is transient, but animation state is not).
     */
    private boolean playingAbilityAnimation = false;

    // ═══════════════════════════════════════════════════════════════════
    // PLAYER-SPECIFIC RUNTIME STATE (not saved)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Current ability's key (for cooldown tracking after completion).
     */
    private transient String currentAbilityKey;

    /**
     * Target for the current ability (can be null for self-targeting).
     */
    private transient EntityLivingBase currentTarget;

    /**
     * Last synced state flags byte for change detection (avoids spamming packets).
     */
    private transient byte lastSyncedFlags = 0;

    /**
     * World time when the last ability was activated (for double-press cancel detection).
     */
    private transient long lastAbilityActivationTime = -1;

    /**
     * Ticks after activation during which a second key press will cancel the ability.
     */
    private static final int CANCEL_WINDOW_TICKS = 10;

    /**
     * Position tracking for teleport detection during ability execution.
     * If the player moves more than {@link #TELEPORT_THRESHOLD_SQ} in a single tick,
     * the ability is interrupted as if the player changed dimensions.
     */
    private transient double lastAbilityTickX, lastAbilityTickY, lastAbilityTickZ;
    private transient boolean trackingAbilityPosition = false;

    /**
     * Squared distance threshold for teleport detection (48 blocks).
     * Normal sprint speed is ~5.6 blocks/tick; this threshold is well above
     * any legitimate per-tick movement including ability-driven dashes.
     */
    private static final double TELEPORT_THRESHOLD_SQ = 48.0 * 48.0;

    // ═══════════════════════════════════════════════════════════════════
    // CONSTRUCTOR
    // ═══════════════════════════════════════════════════════════════════

    public PlayerAbilityData(PlayerData playerData) {
        this.playerData = playerData;
    }

    // ═══════════════════════════════════════════════════════════════════
    // ABSTRACT METHOD IMPLEMENTATIONS
    // ═══════════════════════════════════════════════════════════════════

    @Override
    protected EntityLivingBase getEntity() {
        return playerData.player;
    }

    @Override
    protected EntityLivingBase getTarget() {
        return currentTarget;
    }

    @Override
    protected long getWorldTime() {
        EntityPlayer player = playerData.player;
        return player != null ? player.worldObj.getTotalWorldTime() : 0;
    }

    @Override
    protected void spawnTelegraph(Ability ability, EntityLivingBase target) {
        EntityPlayer player = playerData.player;
        List<TelegraphInstance> telegraphs = ability.createTelegraphs(player, target);
        if (!telegraphs.isEmpty()) {
            ability.setTelegraphInstances(telegraphs);
            if (player instanceof EntityPlayerMP) {
                for (TelegraphInstance telegraph : telegraphs) {
                    TelegraphSpawnPacket.sendToTracking(telegraph, player);
                }
            }
        }
    }

    @Override
    protected void removeTelegraph(Ability ability) {
        EntityPlayer player = playerData.player;
        List<TelegraphInstance> telegraphs = ability.getTelegraphInstances();
        for (TelegraphInstance telegraph : telegraphs) {
            if (player instanceof EntityPlayerMP) {
                TelegraphRemovePacket.sendToDimension(telegraph.getInstanceId(), player.dimension);
            }
        }
        ability.setTelegraphInstances(null);
    }

    @Override
    protected void setAnimationData(Animation animation) {
        playerData.animationData.setEnabled(true);
        playerData.animationData.setAnimation(animation);
        playerData.animationData.updateClient();
        playingAbilityAnimation = true;
    }

    @Override
    protected void clearAnimationData() {
        playerData.animationData.setAnimation(null);
        playerData.animationData.updateClient();

        // Directly send animation clear to the owning player. updateClient() uses
        // getEntitiesWithinAABB to find recipients, but during teleport the player
        // entity hasn't migrated to the new chunk yet — so the AABB search centered
        // on the new position won't find them, and the clear packet is never delivered.
        // This guarantees the player's client always receives the clear.
        EntityPlayer player = playerData.player;
        if (player instanceof EntityPlayerMP) {
            NBTTagCompound data = new NBTTagCompound();
            data.setBoolean("AllowAnimation", playerData.animationData.enabled());
            PacketHandler.Instance.sendToPlayer(
                new UpdateAnimationsPacket(data, player.getCommandSenderName()),
                (EntityPlayerMP) player
            );
        }

        playingAbilityAnimation = false;
    }

    @Override
    protected void playAbilitySound(String sound) {
        if (sound != null && !sound.isEmpty()) {
            EntityPlayer player = playerData.player;
            if (player != null) {
                player.worldObj.playSoundAtEntity(player, sound, 1.0f, 1.0f);
            }
        }
    }

    @Override
    protected void captureLockedRotation() {
        EntityPlayer player = playerData.player;
        lockedYaw = player.rotationYaw;
        lockedPitch = player.rotationPitch;
        rotationLocked = true;
    }

    @Override
    protected void rollCooldown(Ability ability) {
        if (ability.isIgnoreCooldown()) return;

        int duration = ability.getCooldownTicks();
        long endTime = getWorldTime() + duration;

        if (ability.isPerAbilityCooldown()) {
            // Per-ability: only this ability goes on cooldown
            if (currentAbilityKey != null) {
                setPerAbilityCooldown(currentAbilityKey, endTime, duration);
            }
        } else {
            // Global: all global-cooldown abilities share this cooldown
            cooldownEndTime = endTime;
            globalCooldownDuration = duration;
        }
    }

    @Override
    protected void rollChainCooldown(ChainedAbility chain) {
        if (chain.isIgnoreCooldown()) return;

        int duration = chain.getCooldownTicks();
        long endTime = getWorldTime() + duration;

        if (chain.isPerAbilityCooldown()) {
            if (currentAbilityKey != null) {
                setPerAbilityCooldown(currentAbilityKey, endTime, duration);
            }
        } else {
            cooldownEndTime = endTime;
            globalCooldownDuration = duration;
        }
    }

    @Override
    protected void onAbilityComplete() {
        currentAbility = null;
        currentAbilityKey = null;
        currentTarget = null;
        lastAbilityActivationTime = -1;
        syncAbilityStateClear(playerData.player);
    }

    // ═══════════════════════════════════════════════════════════════════
    // HOOK OVERRIDES
    // ═══════════════════════════════════════════════════════════════════

    @Override
    protected void onInterruptComplete() {
        // Player clears state immediately (unlike NPC which ticks through DAZED)
        // Roll cooldown before clearing state — NPC rolls during handleAbilityCompletion
        // after ticking through DAZED, but the player skips DAZED entirely.
        if (!interruptCooldownRolled && currentAbility != null) {
            rollCooldown(currentAbility);
        }
        interruptCooldownRolled = false;

        // Stop the dazed animation that was started in interruptCurrentAbility()
        stopAbilityAnimation();
        currentAbility = null;
        currentAbilityKey = null;
        currentTarget = null;
        lastAbilityActivationTime = -1;
        syncAbilityStateClear(playerData.player);
    }

    // ═══════════════════════════════════════════════════════════════════
    // TICK - Called from player tick handler
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Main tick method - handles ability execution.
     * Should be called every server tick.
     */
    public void tick(EntityPlayer player) {
        if (player.worldObj.isRemote || player.isDead) {
            return;
        }

        // Tick active toggles (independent of currentAbility)
        tickActiveToggles();

        boolean hasActiveAbility = chainDelayRemaining > 0 || (currentAbility != null && currentAbility.isExecuting());

        if (hasActiveAbility) {
            // Detect large position jump (teleport) while ability is executing.
            // Must run BEFORE tickCurrentAbility / applyPositionLock so the raw
            // teleported position is visible before any lock snaps it back.
            if (trackingAbilityPosition) {
                double dx = player.posX - lastAbilityTickX;
                double dy = player.posY - lastAbilityTickY;
                double dz = player.posZ - lastAbilityTickZ;
                if (dx * dx + dy * dy + dz * dz > TELEPORT_THRESHOLD_SQ) {
                    // Player was teleported — clear ability state (same as dimension change)
                    trackingAbilityPosition = false;
                    resetOnTeleport();
                    return;
                }
            }

            // Update tracked position for next tick's comparison
            lastAbilityTickX = player.posX;
            lastAbilityTickY = player.posY;
            lastAbilityTickZ = player.posZ;
            trackingAbilityPosition = true;

            tickCurrentAbility();

            // Apply rotation and position locks after ability tick
            applyRotationControl(player);
            applyPositionLock(player);

            // Sync lock state to client (only sends when flags change)
            syncAbilityStateIfNeeded(player);
        } else {
            trackingAbilityPosition = false;

            // Concurrent entries outlive their chain
            tickConcurrentSlots();

            // Safety: release orphaned locks if no ability is executing
            if (rotationLocked || positionLocked) {
                releaseRotationControl();
                releaseLockedPosition();
                syncAbilityStateClear(player);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // ABILITY ACTIVATION - Called on Special Key press
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Activate the currently selected ability.
     * Called when the player presses the Special Key.
     *
     * @param player The player
     * @return true if the ability was started
     */
    public boolean activateAbility(EntityPlayer player) {
        if (player.worldObj.isRemote) return false;
        if (unlockedAbilities.isEmpty()) return false;
        if (selectedIndex < 0 || selectedIndex >= unlockedAbilities.size()) return false;

        String key = unlockedAbilities.get(selectedIndex);
        return activateAbility(player, key);
    }

    /**
     * Prefix used to identify chained ability keys in the unlocked list.
     */
    public static final String CHAIN_PREFIX = "chain:";

    /**
     * Resolve an action key to an IAbilityAction.
     * Handles "chain:" prefix for chained abilities, otherwise resolves from AbilityController.
     */
    private IAbilityAction resolveActionKey(String key) {
        if (key.startsWith(CHAIN_PREFIX)) {
            return AbilityController.Instance.resolveChainedAbility(key.substring(CHAIN_PREFIX.length()));
        }
        return AbilityController.Instance.resolveAbility(key);
    }

    /**
     * Activate a specific ability by key. Keys prefixed with "chain:" are
     * treated as chained abilities and resolved from {@link AbilityController}.
     *
     * @param player The player
     * @param key    The ability key (built-in or preset name), or "chain:name" for chains
     * @return true if the ability was started
     */
    public boolean activateAbility(EntityPlayer player, String key) {
        if (player.worldObj.isRemote || key == null || key.isEmpty()) return false;

        // Global activation check (e.g., addon-registered restrictions)
        if (!AbilityController.Instance.canPlayerActivate(player)) return false;

        // Can't activate if already executing
        if (currentAbility != null && currentAbility.isExecuting()) return false;
        if (isExecutingChain()) return false;

        // Resolve via unified resolver
        IAbilityAction action = resolveActionKey(key);
        if (action == null) return false;

        // Check user type allows player
        if (!action.getAllowedBy().allowsPlayer()) return false;

        // Check conditions (skip target-requiring ones)
        if (!action.checkConditionsForPlayer(player)) return false;

        // Check player requirement (visibility/availability gate)
        if (!action.isAvailableFor(player)) return false;

        // Dispatch: chain vs ability
        if (action.isChain()) {
            ChainedAbility chain = (ChainedAbility) action;
            if (!chain.isIgnoreCooldown()) {
                if (chain.isPerAbilityCooldown()) {
                    if (isOnPerAbilityCooldown(key)) return false;
                } else {
                    if (isOnCooldown()) return false;
                }
            }

            currentAbilityKey = key;
            currentTarget = null;
            lastAbilityActivationTime = getWorldTime();
            return startChain((ChainedAbility) action, null);
        }

        // Regular ability activation
        Ability ability = (Ability) action;

        // Toggle abilities cycle state instead of executing
        if (ability.isToggleable()) {
            toggleAbility(key);
            return true;
        }

        // Check cooldown (per-ability cooldowns are independent from global)
        if (!ability.isIgnoreCooldown()) {
            if (ability.isPerAbilityCooldown()) {
                if (isOnPerAbilityCooldown(key)) return false;
            } else {
                if (isOnCooldown()) return false;
            }
        }

        // Fire extender start hook (e.g., resource cost checks)
        if (!AbilityController.Instance.fireOnAbilityStart(ability, player, null)) {
            return false;
        }

        // Fire start event (cancelable)
        if (EventHooks.onAbilityStart(ability, player, null)) {
            return false; // Cancelled
        }

        // Start the ability
        currentAbility = ability;
        currentAbilityKey = key;
        currentTarget = null; // Players don't have auto-targets
        lastAbilityActivationTime = getWorldTime();
        ability.start(null);

        if (ability.getPhase() == AbilityPhase.ACTIVE) {
            // Windup was 0 — capture locks for immediate active phase, then execute
            if (ability.isRotationLockedDuringActive()) {
                captureLockedRotation();
            }
            if (ability.isMovementLockedDuringActive() && !ability.movesCasterWhileActive()) {
                captureLockedPosition();
            }
            executeImmediate(ability, currentTarget);
        } else {
            // Normal windup flow
            if (ability.isRotationLockedDuringWindup()) {
                captureLockedRotation();
            }
            if (ability.isMovementLockedDuringWindup() && !ability.hasAbilityMovement()) {
                captureLockedPosition();
            }
            spawnTelegraph(ability, null);
            playAbilitySound(ability.getWindUpSound());
            playAbilityAnimation(ability.getWindUpAnimation());
        }

        // Immediate sync on ability use
        syncToClient();
        return true;
    }

    // ═══════════════════════════════════════════════════════════════════
    // CLIENT SYNC
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Full sync of all ability state to the client.
     * Delegates to {@link PlayerAbilitySyncHelper#syncAbilities(EntityPlayerMP)}.
     */
    public void syncToClient() {
        EntityPlayer player = playerData.player;
        if (player instanceof EntityPlayerMP) {
            PlayerAbilitySyncHelper.syncAbilities((EntityPlayerMP) player);
        }
    }

    /**
     * Lightweight sync of cooldown state only to the client.
     * Delegates to {@link PlayerAbilitySyncHelper#syncAbilityCooldowns(EntityPlayerMP)}.
     */
    public void syncCooldownToClient() {
        EntityPlayer player = playerData.player;
        if (player instanceof EntityPlayerMP) {
            PlayerAbilitySyncHelper.syncAbilityCooldowns((EntityPlayerMP) player);
        }
    }

    @Override
    protected void onToggleStateChanged(String key, boolean active, int state) {
    }

    // ═══════════════════════════════════════════════════════════════════
    // SELECTION
    // ═══════════════════════════════════════════════════════════════════

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setSelectedIndex(int index) {
        if (index == -1 || (index >= 0 && index < unlockedAbilities.size())) {
            this.selectedIndex = index;
        }
    }

    public void selectNext() {
        if (unlockedAbilities.isEmpty()) return;
        selectedIndex = (selectedIndex + 1) % unlockedAbilities.size();
    }

    public void selectPrevious() {
        if (unlockedAbilities.isEmpty()) return;
        selectedIndex = (selectedIndex - 1 + unlockedAbilities.size()) % unlockedAbilities.size();
    }

    public String getSelectedAbilityKey() {
        if (unlockedAbilities.isEmpty() || selectedIndex < 0 || selectedIndex >= unlockedAbilities.size()) {
            return null;
        }
        return unlockedAbilities.get(selectedIndex);
    }

    // ═══════════════════════════════════════════════════════════════════
    // UNLOCKED ABILITIES
    // ═══════════════════════════════════════════════════════════════════

    public List<String> getUnlockedAbilityList() {
        return unlockedAbilities;
    }

    @Override
    public String[] getUnlockedAbilities() {
        return unlockedAbilities.toArray(new String[0]);
    }

    public void setUnlockedAbilities(List<String> abilities) {
        this.unlockedAbilities = abilities != null ? new ArrayList<>(abilities) : new ArrayList<>();
        // Clamp selected index
        if (selectedIndex >= unlockedAbilities.size()) {
            selectedIndex = Math.max(0, unlockedAbilities.size() - 1);
        }
    }

    public void unlockAbility(String key) {
        if (key != null && !key.isEmpty() && !unlockedAbilities.contains(key)) {
            unlockedAbilities.add(key);
        }
    }

    public void lockAbility(String key) {
        unlockedAbilities.remove(key);
        if (selectedIndex >= unlockedAbilities.size()) {
            selectedIndex = Math.max(0, unlockedAbilities.size() - 1);
        }
    }

    public boolean hasUnlockedAbility(String key) {
        return unlockedAbilities.contains(key);
    }

    // ═══════════════════════════════════════════════════════════════════
    // COOLDOWNS (Player-specific overloads)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Check if on cooldown using player reference.
     */
    public boolean isOnCooldown(EntityPlayer player) {
        return player.worldObj.getTotalWorldTime() < cooldownEndTime;
    }

    /**
     * Check if a specific ability key is on cooldown.
     * Respects per-ability cooldown if the ability has it enabled.
     */
    public boolean isOnCooldown(String key, EntityPlayer player) {
        if (AbilityController.Instance != null) {
            Ability ability = AbilityController.Instance.resolveAbility(key);
            if (ability != null && ability.isPerAbilityCooldown()) {
                return isOnPerAbilityCooldown(key);
            }
        }
        return isOnCooldown(player);
    }

    public long getRemainingCooldown(EntityPlayer player) {
        long remaining = cooldownEndTime - player.worldObj.getTotalWorldTime();
        return remaining > 0 ? remaining : 0;
    }

    /**
     * Reset cooldown for a specific ability key.
     * Resets per-ability cooldown if applicable, and global cooldown.
     */
    public void resetCooldown(String key) {
        resetPerAbilityCooldown(key);
        cooldownEndTime = 0;
    }

    /**
     * Reset all cooldowns (global + all per-ability).
     */
    public void resetAllCooldowns() {
        cooldownEndTime = 0;
        resetAllPerAbilityCooldowns();
    }

    // ═══════════════════════════════════════════════════════════════════
    // IPlayerAbilityData INTERFACE
    // ═══════════════════════════════════════════════════════════════════

    @Override
    public boolean activateAbility() {
        return activateAbility(playerData.player);
    }

    @Override
    public boolean activateAbility(String key) {
        return activateAbility(playerData.player, key);
    }

    @Override
    public boolean isOnCooldown() {
        EntityPlayer player = playerData.player;
        if (player == null) return false;
        return isOnCooldown(player);
    }

    @Override
    public boolean isOnCooldown(String key) {
        EntityPlayer player = playerData.player;
        if (player == null) return false;
        return isOnCooldown(key, player);
    }

    @Override
    public void resetCooldown() {
        cooldownEndTime = 0;
        resetAllPerAbilityCooldowns();
    }

    // ═══════════════════════════════════════════════════════════════════
    // INTERRUPTION (convenience overload)
    // ═══════════════════════════════════════════════════════════════════

    public void interruptCurrentAbility() {
        interruptCurrentAbility(null, 0);
    }

    /**
     * Try to cancel the current ability via double-press.
     * Only succeeds if within the cancel window and not in DAZED phase.
     * Also handles cancellation during chain delay (between chain entries).
     *
     * @return true if the ability was cancelled
     */
    public boolean tryCancelAbility() {
        boolean hasExecutingAbility = currentAbility != null && currentAbility.isExecuting();
        boolean isInChainDelay = currentChain != null && chainDelayRemaining > 0;

        if (!hasExecutingAbility && !isInChainDelay) return false;

        // Only allow cancel during WINDUP phase
        if (hasExecutingAbility) {
            AbilityPhase phase = currentAbility.getPhase();
            if (phase != AbilityPhase.WINDUP) return false;
        }

        long worldTime = getWorldTime();
        if (lastAbilityActivationTime < 0 || (worldTime - lastAbilityActivationTime) > CANCEL_WINDOW_TICKS) {
            // Outside cancel window — update time so a quick follow-up press can cancel
            lastAbilityActivationTime = worldTime;
            return false;
        }

        cancelCurrentAbility();
        return true;
    }

    // ═══════════════════════════════════════════════════════════════════
    // ENTITY RECONSTRUCTION RESET
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Handle entity reconstruction events (dimension change, death/respawn, etc.).
     * Cleans up any executing ability state without firing script events (those were
     * already fired on the original entity), clears transient runtime state, and
     * re-syncs ability data to the client on the new entity.
     * <p>
     * This should be called whenever the player's entity object is recreated by Forge,
     * since the client-side entity loses all synced ability state.
     *
     * @param clearCooldowns true to fully reset cooldowns (dimension change),
     *                       false to preserve cooldowns (death/respawn — interrupt already rolled them)
     * @param clearToggles   true to clear active toggles (death/respawn),
     *                       false to keep them (dimension change)
     */
    public void onEntityReconstructed(boolean clearCooldowns, boolean clearToggles) {
        // What was running still owes its cooldown, so a dimension change or a logout cannot skip it
        if (!clearCooldowns && !interruptCooldownRolled) {
            if (currentChain != null) {
                rollChainCooldown(currentChain);
            } else if (currentAbility != null && currentAbility.isExecuting()) {
                rollCooldown(currentAbility);
            }
        }

        // Clean up any executing ability silently (no script events — already fired on old entity)
        if (currentAbility != null && currentAbility.isExecuting()) {
            removeTelegraph(currentAbility);
            currentAbility.interrupt();
            stopAbilityAnimation();
            releaseRotationControl();
            releaseLockedPosition();
        }

        // Clear chain and concurrent state
        if (currentChain != null) currentChain.clearInstanceScript();
        currentChain = null;
        chainEntryIndex = -1;
        chainDelayRemaining = -1;
        interruptConcurrentSlots();

        // Clear all transient state
        currentAbility = null;
        currentAbilityKey = null;
        currentTarget = null;
        lastAbilityActivationTime = -1;

        if (clearCooldowns) {
            cooldownEndTime = 0;
            resetAllPerAbilityCooldowns();
        }
        interruptCooldownRolled = false;

        if (clearToggles) {
            clearActiveToggles();
        }

        // Force-send cleared lock state to client. We must always send this
        // (not gated by lastSyncedFlags != 0) because the NEW entity's client
        // may have stale lock state from before the reconstruction.
        lastSyncedFlags = 0;
        EntityPlayer player = playerData.player;
        if (player instanceof EntityPlayerMP) {
            PlayerAbilityStatePacket.sendToPlayer((EntityPlayerMP) player, (byte) 0, 0, 0);
        }

        // Re-sync full ability data (unlocked list, selection, toggles) to client
        syncToClient();
    }

    /**
     * Fully reset transient ability execution state when changing dimensions.
     * Cooldowns are preserved so dimension changes cannot bypass them.
     * Keeps active toggles (dimension change shouldn't reset ongoing effects).
     */
    public void resetOnDimensionChange() {
        trackingAbilityPosition = false;
        onEntityReconstructed(false, false);
    }

    /**
     * Reset ability state when a large-distance teleport is detected during execution.
     * Same behavior as dimension change: silent cleanup, preserve cooldowns, keep toggles.
     */
    public void resetOnTeleport() {
        onEntityReconstructed(false, false);
    }

    /**
     * Reset ability state after death/respawn.
     * Preserves cooldowns (the death handler interrupted the ability which rolled cooldown
     * via onInterruptComplete) but clears active toggles (death should end ongoing effects).
     */
    public void resetOnRespawn() {
        onEntityReconstructed(false, true);
    }

    /**
     * Reset ability state on login. Clears all transient execution state (current ability,
     * locks, chains, cooldowns) that may have leaked from a previous session via the
     * PlayerData cache. Toggles are NOT cleared — they are restored from NBT by readFromNBT.
     * <p>
     * Does NOT send packets — called before the client's sync state is initialized.
     * The caller must trigger a full ability sync afterwards (e.g. via syncToClient).
     */
    public void resetOnLogin() {
        trackingAbilityPosition = false;

        // Silently clean up any stale executing ability
        if (currentAbility != null && currentAbility.isExecuting()) {
            removeTelegraph(currentAbility);
            currentAbility.interrupt();
            stopAbilityAnimation();
            releaseRotationControl();
            releaseLockedPosition();
        }

        // Clear chain and concurrent state
        if (currentChain != null) currentChain.clearInstanceScript();
        currentChain = null;
        chainEntryIndex = -1;
        chainDelayRemaining = -1;
        interruptConcurrentSlots();

        // Clear all transient state
        currentAbility = null;
        currentAbilityKey = null;
        currentTarget = null;
        lastAbilityActivationTime = -1;

        interruptCooldownRolled = false;

        // Reset sync tracking so next sync sends fresh state
        lastSyncedFlags = 0;
    }

    /**
     * Clean up ability state on disconnect. Interrupts any executing ability (fires events,
     * rolls cooldown) before the player entity goes away, then clears all transient state.
     * This ensures scripts receive proper interrupt/complete events and prevents stale state
     * from leaking into the next session via the PlayerData cache.
     */
    public void resetOnDisconnect() {
        // Interrupt with events so scripts know the ability ended
        if (currentAbility != null && currentAbility.isExecuting()) {
            interruptCurrentAbility(null, 0);
        }
        // Clear any remaining transient state (chains, locks)
        // Don't clear toggles — they were already saved to NBT by this point
        // Don't clear cooldowns — they persist across sessions
        onEntityReconstructed(false, false);
    }

    // ═══════════════════════════════════════════════════════════════════
    // DAMAGE HANDLING
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Handle damage taken while an ability is executing.
     * Called from LivingHurtEvent BEFORE damage is applied to health.
     * Triggers Guard counter detection and handles ability interruption.
     *
     * @param source The damage source
     * @param amount The damage amount (post-armor)
     * @return The modified damage amount (reduced by guard, or 0 if counter absorbs)
     */
    public float onDamage(DamageSource source, float amount) {
        if (currentAbility == null || !currentAbility.isExecuting()) {
            return amount;
        }
        if (currentAbility.isInvulnerableForCurrentPhase()) {
            return 0;
        }

        if (currentAbility != null && currentAbility.canInterrupt(source)) {
            interruptCurrentAbility(source, amount);
        }

        return amount;
    }

    // ═══════════════════════════════════════════════════════════════════
    // STATE QUERIES (Player-specific)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Check if the player's movement should be locked due to an executing ability.
     * Used by the tick handler to restrict player movement during ability phases.
     */
    public boolean isMovementLocked() {
        return currentAbility != null && currentAbility.isExecuting()
            && currentAbility.isMovementLockedForCurrentPhase();
    }

    /**
     * Returns true if an ability-driven animation is currently playing.
     * Used by PlayerData.onLogin() to detect orphaned ability animations.
     */
    public boolean isPlayingAbilityAnimation() {
        return playingAbilityAnimation;
    }

    /**
     * Clears an orphaned ability animation (e.g. after relog when the ability is gone).
     * Stops the animation and resets the tracking flag.
     */
    public void clearOrphanedAbilityAnimation() {
        stopAbilityAnimation();
    }

    // ═══════════════════════════════════════════════════════════════════
    // ROTATION CONTROL (Player-specific application)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Apply rotation control on the server side.
     * Enforces locked rotation values on the player entity.
     */
    private void applyRotationControl(EntityPlayer player) {
        if (!rotationLocked || currentAbility == null) return;

        if (currentAbility.isRotationLockedForCurrentPhase()) {
            player.rotationYaw = lockedYaw;
            player.rotationPitch = lockedPitch;
            player.prevRotationYaw = lockedYaw;
            player.prevRotationPitch = lockedPitch;
            if (player instanceof EntityPlayerMP) {
                player.rotationYawHead = lockedYaw;
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // POSITION LOCKING (Player-specific application)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Apply position lock on the server side.
     * Snaps player back to locked position and zeroes motion.
     */
    private void applyPositionLock(EntityPlayer player) {
        if (!positionLocked) return;

        player.setPosition(lockedPosX, lockedPosY, lockedPosZ);
        player.prevPosX = lockedPosX;
        player.prevPosY = lockedPosY;
        player.prevPosZ = lockedPosZ;
        player.motionX = 0;
        player.motionY = 0;
        player.motionZ = 0;
    }

    // ═══════════════════════════════════════════════════════════════════
    // ABILITY STATE SYNC
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Build the current ability state flags byte.
     */
    private byte getAbilityStateFlags() {
        byte flags = 0;
        if (currentAbility == null || !currentAbility.isExecuting()) return flags;

        if (currentAbility.isMovementLockedForCurrentPhase()) {
            flags |= PlayerAbilityStatePacket.FLAG_MOVEMENT_LOCKED;
        }
        if (rotationLocked && currentAbility.isRotationLockedForCurrentPhase()) {
            flags |= PlayerAbilityStatePacket.FLAG_ROTATION_LOCKED;
        }
        if (currentAbility.hasAbilityMovement()
            && (currentAbility.getPhase() == AbilityPhase.ACTIVE || currentAbility.getPhase() == AbilityPhase.WINDUP)) {
            flags |= PlayerAbilityStatePacket.FLAG_HAS_ABILITY_MOVEMENT;
        }
        if (positionLocked) {
            flags |= PlayerAbilityStatePacket.FLAG_POSITION_LOCKED;
        }
        if (wasFlyingAtLock) {
            flags |= PlayerAbilityStatePacket.FLAG_WAS_FLYING_AT_LOCK;
        }
        if (currentAbility.getPhase() == AbilityPhase.ACTIVE) {
            flags |= PlayerAbilityStatePacket.FLAG_ACTIVE_PHASE;
        }
        return flags;
    }

    /**
     * Send ability state to client if flags changed since last sync.
     */
    private void syncAbilityStateIfNeeded(EntityPlayer player) {
        if (!(player instanceof EntityPlayerMP)) return;
        byte flags = getAbilityStateFlags();
        if (flags != lastSyncedFlags) {
            lastSyncedFlags = flags;
            PlayerAbilityStatePacket.sendToPlayer((EntityPlayerMP) player, flags, lockedYaw, lockedPitch);
        }
    }

    /**
     * Send cleared (all-zero) state to client. Called on ability completion/interrupt.
     */
    private void syncAbilityStateClear(EntityPlayer player) {
        if (!(player instanceof EntityPlayerMP)) return;
        if (lastSyncedFlags != 0) {
            lastSyncedFlags = 0;
            PlayerAbilityStatePacket.sendToPlayer((EntityPlayerMP) player, (byte) 0, 0, 0);
        }
    }

    /**
     * Periodic safety check: if no ability is executing but the client may have
     * stale lock flags, send a clear. Prevents stuck clients from missed packets.
     */
    public void ensureLockStateClear() {
        if (isExecutingAbility() || isExecutingChain()) return;
        EntityPlayer player = playerData.player;
        if (!(player instanceof EntityPlayerMP)) return;
        if (lastSyncedFlags != 0) {
            lastSyncedFlags = 0;
            PlayerAbilityStatePacket.sendToPlayer((EntityPlayerMP) player, (byte) 0, 0, 0);
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // NBT SERIALIZATION
    // ═══════════════════════════════════════════════════════════════════

    public void writeToNBT(NBTTagCompound compound) {
        NBTTagList list = new NBTTagList();
        for (String key : unlockedAbilities) {
            list.appendTag(new NBTTagString(key));
        }
        compound.setTag("PlayerAbilities", list);
        compound.setInteger("PlayerAbilitySelected", selectedIndex);
        compound.setBoolean("AbilityAnimating", playingAbilityAnimation);

        // Active toggles (compound format with state)
        NBTTagList toggleList = new NBTTagList();
        for (Map.Entry<String, AbilityToggleEntry> entry : activeToggles.entrySet()) {
            NBTTagCompound toggleNbt = new NBTTagCompound();
            toggleNbt.setString("Key", entry.getKey());
            toggleNbt.setInteger("State", entry.getValue().getState());
            toggleList.appendTag(toggleNbt);
        }
        compound.setTag("ActiveToggles", toggleList);

        NBTTagCompound cooldowns = new NBTTagCompound();
        cooldowns.setLong("GlobalEnd", cooldownEndTime);
        cooldowns.setInteger("GlobalDuration", globalCooldownDuration);
        NBTTagList perAbilityList = new NBTTagList();
        for (Map.Entry<String, Long> entry : perAbilityCooldownEndTimes.entrySet()) {
            NBTTagCompound cooldownNbt = new NBTTagCompound();
            cooldownNbt.setString("Key", entry.getKey());
            cooldownNbt.setLong("End", entry.getValue());
            Integer duration = perAbilityCooldownDurations.get(entry.getKey());
            cooldownNbt.setInteger("Duration", duration == null ? 0 : duration);
            perAbilityList.appendTag(cooldownNbt);
        }
        cooldowns.setTag("PerAbility", perAbilityList);
        compound.setTag("AbilityCooldowns", cooldowns);
    }

    public void readFromNBT(NBTTagCompound compound) {
        unlockedAbilities.clear();
        if (compound.hasKey("PlayerAbilities")) {
            NBTTagList list = compound.getTagList("PlayerAbilities", 8); // 8 = string tag
            for (int i = 0; i < list.tagCount(); i++) {
                String key = list.getStringTagAt(i);
                if (key != null && !key.isEmpty()) {
                    unlockedAbilities.add(key);
                }
            }
        }
        selectedIndex = compound.getInteger("PlayerAbilitySelected");

        // Prune abilities that no longer exist (deleted custom abilities or removed built-ins)
        validateUnlockedAbilities();

        if (selectedIndex >= unlockedAbilities.size()) {
            selectedIndex = Math.max(0, unlockedAbilities.size() - 1);
        }
        playingAbilityAnimation = compound.getBoolean("AbilityAnimating");

        // Active toggles - restore state directly (no onToggle callback during load)
        activeToggles.clear();
        if (compound.hasKey("ActiveToggles")) {
            NBTTagList toggleNbt = compound.getTagList("ActiveToggles", 10); // 10 = TAG_COMPOUND
            for (int i = 0; i < toggleNbt.tagCount(); i++) {
                NBTTagCompound entry = toggleNbt.getCompoundTagAt(i);
                String key = entry.getString("Key");
                int state = entry.hasKey("State") ? entry.getInteger("State") : 1;
                setToggleEntryDirect(key, state);
            }
        }

        if (compound.hasKey("AbilityCooldowns")) {
            cooldownEndTime = 0;
            globalCooldownDuration = 0;
            resetAllPerAbilityCooldowns();

            NBTTagCompound cooldowns = compound.getCompoundTag("AbilityCooldowns");
            cooldownEndTime = cooldowns.getLong("GlobalEnd");
            globalCooldownDuration = cooldowns.getInteger("GlobalDuration");
            NBTTagList perAbilityList = cooldowns.getTagList("PerAbility", 10); // 10 = TAG_COMPOUND
            for (int i = 0; i < perAbilityList.tagCount(); i++) {
                NBTTagCompound entry = perAbilityList.getCompoundTagAt(i);
                String key = entry.getString("Key");
                if (key == null || key.isEmpty()) continue;
                perAbilityCooldownEndTimes.put(key, entry.getLong("End"));
                perAbilityCooldownDurations.put(key, entry.getInteger("Duration"));
            }
        }
    }

    /**
     * Remove any unlocked ability keys that can no longer be resolved or
     * are no longer allowed for players (e.g. NPC-only abilities).
     * Called during load to clean up references to deleted/restricted abilities.
     * Supports both regular ability keys and "chain:" prefixed chained ability keys.
     */
    private void validateUnlockedAbilities() {
        if (AbilityController.Instance == null) return;
        if (playerData == null || !(playerData.player instanceof EntityPlayerMP)) return;

        Iterator<String> it = unlockedAbilities.iterator();
        while (it.hasNext()) {
            String key = it.next();
            IAbilityAction resolved = resolveActionKey(key);
            if (resolved == null) {
                it.remove();
                LogWriter.info("Removed invalid ability reference from player data: " + key);
            } else if (!resolved.getAllowedBy().allowsPlayer()) {
                it.remove();
                LogWriter.info("Removed non-player ability from player data: " + key);
            }
        }
    }
}
