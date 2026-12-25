package kamkeel.npcs.controllers.data.ability;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import kamkeel.npcs.controllers.AbilityController;
import kamkeel.npcs.controllers.data.ability.data.AbilityIconData;
import kamkeel.npcs.controllers.data.ability.data.IAbilityAction;
import kamkeel.npcs.controllers.data.ability.enums.AbilityPhase;
import kamkeel.npcs.controllers.data.ability.data.effect.AbilityPotionEffect;
import kamkeel.npcs.controllers.data.ability.enums.InvulnerableMode;
import kamkeel.npcs.controllers.data.ability.enums.LockMode;
import kamkeel.npcs.controllers.data.ability.preview.PreviewEntityHandler;
import kamkeel.npcs.controllers.data.ability.util.AbilityTargetHelper;
import kamkeel.npcs.controllers.data.ability.gui.IAbilityFieldProvider;
import kamkeel.npcs.controllers.data.ability.enums.RotationMode;
import kamkeel.npcs.controllers.data.ability.enums.TargetingMode;
import kamkeel.npcs.controllers.data.ability.enums.UserType;
import kamkeel.npcs.controllers.data.ability.conditions.AbilityCondition;
import kamkeel.npcs.controllers.data.telegraph.Telegraph;
import kamkeel.npcs.controllers.data.telegraph.TelegraphInstance;
import kamkeel.npcs.controllers.data.telegraph.TelegraphType;
import kamkeel.npcs.entity.EntityEnergyBarrier;
import kamkeel.npcs.entity.EntityEnergyProjectile;
import kamkeel.npcs.entity.EntityEnergyDome;
import kamkeel.npcs.entity.EntityEnergyPanel;
import kamkeel.npcs.util.AttributeAttackUtil;
import kamkeel.npcs.util.FileNameHelper;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.DamageSource;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.StatCollector;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import noppes.npcs.NpcDamageSource;
import noppes.npcs.config.ConfigMain;
import noppes.npcs.api.INbt;
import noppes.npcs.api.ability.IAbility;
import noppes.npcs.client.gui.advanced.SubGuiAbilityConfig;
import noppes.npcs.client.gui.builder.FieldDef;
import noppes.npcs.client.gui.util.IAbilityConfigCallback;
import noppes.npcs.controllers.AnimationController;
import noppes.npcs.controllers.data.IScriptUnit;
import noppes.npcs.controllers.TagController;
import noppes.npcs.controllers.data.Animation;
import noppes.npcs.controllers.data.Frame;
import noppes.npcs.controllers.data.AbilityScript;
import noppes.npcs.entity.EntityNPCInterface;
import noppes.npcs.EventHooks;
import noppes.npcs.scripted.NpcAPI;
import noppes.npcs.controllers.MagicController;
import noppes.npcs.controllers.data.Magic;
import noppes.npcs.controllers.data.MagicData;
import noppes.npcs.controllers.data.MagicEntry;
import noppes.npcs.controllers.data.PlayerData;
import noppes.npcs.client.gui.advanced.SubGuiAbilityMagic;
import noppes.npcs.scripted.event.AbilityEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

public abstract class Ability implements IAbility, IAbilityAction {

    // ═══════════════════════════════════════════════════════════════════
    // CONFIGURATION (saved to NBT)
    // ═══════════════════════════════════════════════════════════════════

    protected String id = "";              // UUID for custom, registry key for built-in
    protected String name = "";             // Unique file key / identifier
    protected String displayName = "";      // Cosmetic name (falls back to name when empty)
    protected String typeId = "";           // e.g., "ability.cnpc.slam" (also used as lang key)

    // Selection
    protected int weight = 10;
    protected boolean enabled = true;
    protected List<AbilityCondition> conditions = new ArrayList<>();

    // Targeting
    protected TargetingMode targetingMode = TargetingMode.AGGRO_TARGET;
    protected float minRange = 0;
    protected float maxRange = 20;

    // Timing (ticks)
    protected int cooldownTicks = 0;      // Added to global cooldown after ability completes
    protected int windUpTicks = 20;
    protected boolean syncWindupWithAnimation = true;
    protected int dazedTicks = 80;        // Only used when interrupted during WINDUP (if interruptible)

    // Interruption
    protected boolean interruptible = true;
    protected InvulnerableMode invulnerableMode = InvulnerableMode.NONE;
    protected boolean ignoreIFrames = false;

    // Feedback
    protected LockMode lockMovement = LockMode.WINDUP;
    protected RotationMode rotationMode = RotationMode.FREE;
    protected LockMode rotationPhase = LockMode.WINDUP_AND_ACTIVE;
    protected float trackSpeed = 0;       // 0 = instant tracking. Linear tracking speed in blocks/second.
    protected int windUpColor = 0x80FF4400;   // Telegraph color during wind up
    protected int activeColor = 0xC0FF0000;   // Telegraph warning/active color

    // Sounds
    protected String windUpSound = "";        // Sound to play when wind up starts
    protected String activeSound = "";        // Sound to play when active phase starts

    // Animations (global animation IDs, -1 = none)
    protected int windUpAnimationId = -1;     // Animation to play during wind up (user animations)
    protected int activeAnimationId = -1;     // Animation to play during active phase (user animations)
    protected int dazedAnimationId = -1;     // Animation to play during dazed phase (user animations)

    // Built-in animation names (empty = none, takes priority over IDs if set)
    protected String windUpAnimationName = "";   // Built-in animation name for wind up
    protected String activeAnimationName = "";   // Built-in animation name for active phase
    protected String dazedAnimationName = "Ability_Generic_Dazed";   // Built-in animation name for dazed phase

    // Telegraph configuration
    protected boolean showTelegraph = true;
    protected TelegraphType telegraphType = TelegraphType.CIRCLE;
    protected float telegraphHeightOffset = 0.1f;

    // Custom data for external mods
    protected NBTTagCompound customData = new NBTTagCompound();

    // Tags
    protected HashSet<UUID> tagUUIDs = new HashSet<>();

    // Magic data — defines magic types and damage splits for this ability
    protected MagicData magicData = new MagicData();

    // User type restriction
    protected UserType allowedBy = UserType.BOTH;

    // Cooldown override
    protected boolean ignoreCooldown = false;

    // Per-ability cooldown: if true, this ability has its own independent cooldown
    // instead of sharing the global cooldown with other abilities
    protected boolean perAbilityCooldown = false;

    // Free on Cast: if true, ability enters cooldown immediately after entities are spawned,
    // allowing the caster to use other abilities while summoned entities remain active
    protected boolean freeOnCast = false;

    // ═══════════════════════════════════════════════════════════════════
    // BUILT-IN (set in constructor via configureAsBuiltIn, NOT persisted)
    // ═══════════════════════════════════════════════════════════════════

    protected transient boolean builtIn = false;
    protected transient String registryKey;

    // Default icon layers (set in subclass constructors, NOT persisted)
    protected transient DefaultIconLayer[] defaultIconLayers = null;
    protected transient int defaultIconWidth = 48;
    protected transient int defaultIconHeight = 48;

    /**
     * Optional player requirement predicate. When set, the ability is only visible
     * and usable by players for whom this predicate returns true.
     * Evaluated on-demand (no polling). Null means no requirement (always available).
     * <p>
     * This is transient — set programmatically by addons, not saved to NBT.
     */
    protected transient Predicate<EntityPlayer> playerRequirement;

    /**
     * A single layer of a default ability icon. Each layer has a texture,
     * an optional dynamic color source, and optional per-state texture variants.
     */
    public static class DefaultIconLayer {
        public final String texture;
        public final String[] stateTextures;
        public final java.util.function.IntSupplier colorSource;

        public DefaultIconLayer(String texture, String[] stateTextures, java.util.function.IntSupplier colorSource) {
            this.texture = texture;
            this.stateTextures = stateTextures;
            this.colorSource = colorSource;
        }

        public DefaultIconLayer(String texture, java.util.function.IntSupplier colorSource) {
            this(texture, null, colorSource);
        }

        /** Layer with no color tinting (renders as white). */
        public DefaultIconLayer(String texture) {
            this(texture, null, null);
        }

        /** Resolve texture for a given toggle state. Falls back to base texture. */
        public String getTextureForState(int state) {
            if (state > 0 && stateTextures != null && state - 1 < stateTextures.length) {
                return stateTextures[state - 1];
            }
            return texture;
        }

        public int getColor() {
            return colorSource != null ? colorSource.getAsInt() : 0xFFFFFF;
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // TOGGLE CONFIGURATION (saved to NBT for custom abilities)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Number of toggle states. 0 = not toggleable, 1 = binary on/off, 2+ = multi-state cycling.
     * Cycling order: Off(0) -> State 1 -> State 2 -> ... -> State N -> Off(0)
     */
    protected int toggleStates = 0;

    /**
     * Whether the toggled-ON state ticks each game tick (e.g., Kaioken drains ki per tick)
     */
    protected boolean hasActiveToggle = false;

    /**
     * Optional display labels for each toggle state (1-indexed).
     * Used in ability wheel/hotbar to show current state name.
     * Null means no labels. Array length should match toggleStates.
     */
    protected String[] toggleStateLabels;

    // Configurable potion effects
    protected List<AbilityPotionEffect> effects = new ArrayList<>();

    // Burst
    protected boolean burstEnabled = false;
    protected int burstAmount = 0;             // number of EXTRA repetitions
    protected int burstDelay = 0;              // ticks between bursts
    protected boolean burstReplayAnimations = true;
    protected boolean burstOverlap = false;    // if true, don't wait for entity death between bursts

    // ═══════════════════════════════════════════════════════════════════
    // EXECUTION STATE (not saved, reset each combat)
    // ═══════════════════════════════════════════════════════════════════

    protected transient AbilityPhase phase = AbilityPhase.IDLE;
    protected transient int currentTick = 0;
    protected transient EntityLivingBase currentTarget;
    protected transient long executionStartTime;
    protected transient List<TelegraphInstance> telegraphInstances = new ArrayList<>();

    // Burst execution state
    protected transient int burstIndex = 0;
    protected transient List<Entity> burstEntities = new ArrayList<>();

    // Per-instance script (isolated per execution, not saved to NBT)
    protected transient AbilityScript instanceScript;
    protected transient float damageMultiplier = 1.0f; // Ability-internal damage scaling (e.g., Slam height)

    // ═══════════════════════════════════════════════════════════════════
    // PREVIEW STATE (client-side only, not saved)
    // ═══════════════════════════════════════════════════════════════════

    protected transient boolean previewMode = false;
    protected transient PreviewEntityHandler previewEntityHandler;

    // ═══════════════════════════════════════════════════════════════════
    // GUI CONTEXT (client-side only, not saved)
    // ═══════════════════════════════════════════════════════════════════

    protected transient boolean npcInlineEdit = false;

    // ═══════════════════════════════════════════════════════════════════
    // ABSTRACT METHODS
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Called first tick of ACTIVE phase.
     * For burst without replay (burstReplayAnimations=false), this is called directly
     * after BURST_DELAY without a preceding windup. Check isBurstRefire() or null-check
     * entity state to detect and handle the burst refire case.
     */
    public abstract void onExecute(EntityLivingBase caster, EntityLivingBase target);

    /**
     * Called every tick of ACTIVE phase
     */
    public abstract void onActiveTick(EntityLivingBase caster, EntityLivingBase target, int tick);

    /**
     * Write type-specific config to NBT
     */
    public abstract void writeTypeNBT(NBTTagCompound nbt);

    /**
     * Read type-specific config from NBT
     */
    public abstract void readTypeNBT(NBTTagCompound nbt);

    // ═══════════════════════════════════════════════════════════════════
    // OPTIONAL OVERRIDES
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Returns true if this ability type deals damage.
     * Override in non-damaging subclasses to return false.
     * Used by external mods to determine whether to show
     * damage-related configuration (e.g., DBC stats tab).
     */
    public boolean hasDamage() {
        return true;
    }

    /**
     * Returns true if this ability type uses magic data.
     * By default, any ability that deals damage also has magic.
     * Override in subclasses like Barrier that need magic but don't deal direct damage.
     */
    public boolean hasMagic() {
        return hasDamage();
    }

    // ── Display methods for inventory preview ──────────────────────

    /** Base damage for preview display. Override in damaging types. */
    public float getDisplayDamage() { return 0; }

    /** True if getDisplayDamage() is damage-per-second (e.g., Hazard). */
    public boolean isDisplayDamageDPS() { return false; }

    /** Base barrier health for preview display. Override in barrier types. */
    public float getDisplayBarrierHealth() { return 0; }

    /** True if this ability reflects projectiles. */
    public boolean isDisplayReflect() { return false; }

    /** Reflection strength percentage (0-100). */
    public float getDisplayReflectStrength() { return 0; }

    /** True if this ability absorbs projectiles. */
    public boolean isDisplayAbsorbing() { return false; }

    /**
     * Override to provide variant templates for this ability type.
     * When a user creates this ability type, they will be shown a selection dialog
     * with the returned variants. If empty or single-entry, the dialog is skipped.
     */
    public List<AbilityVariant> getVariants() {
        return Collections.emptyList();
    }

    /**
     * Whether this ability type supports the burst system.
     * Override to return false for abilities that shouldn't repeat (Guard, Heal, Sweeper, etc.).
     */
    public boolean allowBurst() {
        return true;
    }

    /**
     * Whether this ability supports overlap mode for burst (entities from previous bursts keep flying).
     * Override to return true for entity-spawning projectile abilities (Orb, Beam, Disc, LaserShot).
     */
    public boolean allowOverlap() {
        return false;
    }

    /**
     * Whether this ability can run concurrently alongside the primary ability in a chain.
     * Override to return true for passive/effect abilities that don't need exclusive animations.
     * Concurrent abilities skip animations entirely and run their tick/execute logic independently.
     */
    public boolean isConcurrentCapable() {
        return false;
    }

    /**
     * Whether this ability type supports the Free on Cast option.
     * Override to return true for abilities that spawn persistent entities (projectiles, barriers, zones, sweeper).
     */
    public boolean allowFreeOnCast() {
        return false;
    }

    /**
     * Detach all spawned entities (let them live independently) without killing them.
     * Called during signalCompletion() when freeOnCast is enabled.
     * Override in subclasses to null entity references without calling setDead().
     */
    public void detach() {
    }

    // ═══════════════════════════════════════════════════════════════════
    // TOGGLE CALLBACKS (optional overrides for toggleable abilities)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Called whenever the toggle state changes (activation, deactivation, or mid-cycling).
     * Override to apply/remove effects based on state transitions.
     *
     * @param caster   The entity
     * @param oldState Previous state (0 = was off)
     * @param newState New state (0 = now off, 1+ = active state)
     */
    public void onToggle(EntityLivingBase caster, int oldState, int newState) {
    }

    /**
     * Called every tick while this toggle is active (only if hasActiveToggle is true).
     * Override for per-tick effects (e.g., ki drain for Kaioken).
     *
     * @param state Current toggle state (1-based)
     * @return true to keep the toggle active, false to auto-deactivate
     */
    public boolean onToggleTick(EntityLivingBase caster, int tickCount, int state) {
        return true;
    }

    /**
     * Whether this ability is ready for auto-completion during burst overlap mode.
     * Override to delay auto-completion until all staggered projectiles have been fired.
     *
     * @param activeTick the current tick within the ACTIVE phase
     */
    public boolean isReadyForBurstCompletion(int activeTick) {
        return true;
    }

    public void onWindUpTick(EntityLivingBase caster, EntityLivingBase target, int tick) {}

    public void onInterrupt(EntityLivingBase caster, DamageSource source, float damage) {}

    public void onComplete(EntityLivingBase caster, EntityLivingBase target) {}

    /**
     * Called when the ability enters BURST_DELAY between burst iterations.
     * Override in subclasses to reset transient state that should not carry
     * across burst repetitions (e.g., movement direction, hit entity lists).
     * <p>
     * Unlike {@link #cleanup()}, this does NOT kill spawned entities (they may
     * still be in flight for overlap mode).
     */
    public void resetForBurst() {}

    /**
     * Apply damage to an entity with ability hit event support.
     * Fires the abilityHit script event, allowing scripts to modify or cancel the damage.
     *
     * @param caster    The entity executing the ability (NPC or Player)
     * @param hitEntity The entity being hit
     * @param damage    The damage amount
     * @param knockback The horizontal knockback
     * @return true if damage was applied (not cancelled), false if cancelled
     */
    protected boolean applyAbilityDamage(EntityLivingBase caster, EntityLivingBase hitEntity,
                                         float damage, float knockback) {
        double dx = hitEntity.posX - caster.posX;
        double dz = hitEntity.posZ - caster.posZ;
        return applyAbilityDamageInternal(caster, hitEntity, damage, knockback, 0.0f, dx, dz);
    }

    /**
     * Apply damage to an entity with ability hit event support and custom knockback direction.
     * Fires the abilityHit script event, allowing scripts to modify or cancel the damage.
     *
     * @param caster        The entity executing the ability (NPC or Player)
     * @param hitEntity     The entity being hit
     * @param damage        The damage amount
     * @param knockback     The horizontal knockback
     * @param knockbackDirX The X component of knockback direction
     * @param knockbackDirZ The Z component of knockback direction
     * @return true if damage was applied (not cancelled), false if cancelled
     */
    protected boolean applyAbilityDamageWithDirection(EntityLivingBase caster, EntityLivingBase hitEntity,
                                                      float damage, float knockback,
                                                      double knockbackDirX, double knockbackDirZ) {
        return applyAbilityDamageInternal(caster, hitEntity, damage, knockback, 0.0f, knockbackDirX, knockbackDirZ);
    }

    /**
     * Clears hurt resistance before damage and returns the previous value so it can be restored later.
     */
    public static int clearHurtResistanceIfNeeded(EntityLivingBase target, boolean ignoreIFrames) {
        if (!ignoreIFrames || target == null) {
            return -1;
        }
        int previous = target.hurtResistantTime;
        target.hurtResistantTime = 0;
        return previous;
    }

    /**
     * Restores hurt resistance after damage when {@link #clearHurtResistanceIfNeeded} was used.
     */
    public static void restoreHurtResistanceIfNeeded(EntityLivingBase target, boolean ignoreIFrames, int previous) {
        if (!ignoreIFrames || target == null || previous < 0) {
            return;
        }
        target.hurtResistantTime = previous;
    }

    /**
     * Internal unified damage application method.
     * All public damage methods delegate to this.
     * Supports both NPC and Player casters.
     */
    private boolean applyAbilityDamageInternal(EntityLivingBase caster, EntityLivingBase hitEntity,
                                               float damage, float knockback, float knockbackUp,
                                               double knockbackDirX, double knockbackDirZ) {
        // Fire hit event (unified — works for both NPC and Player casters)
        AbilityEvent.HitEvent hitEvent = new AbilityEvent.HitEvent(
            caster, this, currentTarget, hitEntity, damage, knockback, knockbackUp);
        if (EventHooks.onAbilityHit(this, hitEvent)) {
            return false; // Cancelled
        }
        damage = hitEvent.getDamage();
        knockback = hitEvent.getKnockback();
        knockbackUp = hitEvent.getKnockbackUp();

        // Save velocity before damage to cancel vanilla knockback when ability knockback is zero
        double prevMotionX = hitEntity.motionX;
        double prevMotionY = hitEntity.motionY;
        double prevMotionZ = hitEntity.motionZ;

        // Apply damage
        if (damage > 0) {
            int previousHurtResistantTime = clearHurtResistanceIfNeeded(hitEntity, ignoreIFrames);
            try {
                // Check for ability extenders (e.g., DBC Addon damage routing)
                boolean handled = AbilityController.Instance.fireOnAbilityDamage(
                    this, caster, hitEntity, damage, knockback, knockbackUp,
                    knockbackDirX, knockbackDirZ, 1.0f);
                if (!handled) {
                    float finalDamage = damage;

                    // Apply magic pipeline for player and NPC casters
                    MagicData resolved = resolveMagicData(caster);
                    if (resolved != null && !resolved.isEmpty()) {
                        finalDamage = AttributeAttackUtil.calculateAbilityDamage(
                            caster, hitEntity, damage, resolved);
                    }

                    // Default damage path
                    if (caster instanceof EntityNPCInterface) {
                        hitEntity.attackEntityFrom(new NpcDamageSource("mob", (EntityNPCInterface) caster), finalDamage);
                    } else if (caster instanceof EntityPlayer) {
                        hitEntity.attackEntityFrom(DamageSource.causePlayerDamage((EntityPlayer) caster), finalDamage);
                    } else {
                        hitEntity.attackEntityFrom(DamageSource.causeMobDamage(caster), finalDamage);
                    }
                }
            } finally {
                restoreHurtResistanceIfNeeded(hitEntity, ignoreIFrames, previousHurtResistantTime);
            }
        }

        // Apply knockback if any, otherwise restore velocity to cancel vanilla knockback
        if (knockback > 0 || knockbackUp > 0) {
            applyKnockback(hitEntity, knockbackDirX, knockbackDirZ, knockback, knockbackUp);
        } else {
            hitEntity.motionX = prevMotionX;
            hitEntity.motionY = prevMotionY;
            hitEntity.motionZ = prevMotionZ;
            hitEntity.velocityChanged = true;
        }

        return true;
    }

    private void applyKnockback(EntityLivingBase hitEntity, double dirX, double dirZ, float knockback, float knockbackUp) {
        double len = Math.sqrt(dirX * dirX + dirZ * dirZ);
        double x = 0;
        double z = 0;
        if (len > 0) {
            x = (dirX / len) * knockback * 0.5;
            z = (dirZ / len) * knockback * 0.5;
        }
        double y = knockbackUp > 0 ? knockbackUp : 0.1D;
        hitEntity.addVelocity(x, y, z);
        hitEntity.velocityChanged = true;
    }

    /**
     * Applies all configured effects to the given entity.
     * Call this after damage is applied to the target.
     *
     * @param entity The entity to apply effects to
     */
    protected void applyEffects(EntityLivingBase entity) {
        if (entity == null || effects.isEmpty()) {
            return;
        }
        for (AbilityPotionEffect effect : effects) {
            effect.apply(entity);
        }
    }

    public float getTelegraphRadius() {
        return 5.0f;
    }

    public float getTelegraphLength() {
        return 5.0f;
    }

    public float getTelegraphWidth() {
        return 2.0f;
    }

    public float getTelegraphAngle() {
        return 45.0f;
    }

    public float getTelegraphInnerRadius() {
        return 0.0f;
    }

    /**
     * Override to return true if the ability type manages its own telegraph GUI controls.
     * When true, the base class will skip adding the default telegraph section.
     */
    public boolean hasOwnTelegraphControls() {
        return false;
    }

    /**
     * Returns true if the caster is a player (not an NPC).
     * Use this instead of checking {@code target != null} to make NPC/Player
     * code paths explicit and readable.
     * <p>
     * NPCs always have an aggro target passed to ability methods.
     * Players never do — they use look direction for aiming instead.
     */
    protected final boolean isPlayerCaster(EntityLivingBase caster) {
        return caster instanceof EntityPlayer;
    }

    /**
     * Whether the telegraph should remain visible during the ACTIVE phase.
     * Default: false (telegraph removed at WINDUP→ACTIVE transition).
     * Override for abilities where the active phase IS the attack (e.g., sweeping/spinning attacks)
     * so the telegraph stays visible while damage is being dealt.
     */
    public boolean keepTelegraphDuringActive() {
        return false;
    }

    /**
     * Returns true if this ability plays its active sound itself, as it acts,
     * so none is played as the active phase begins after a windup.
     */
    public boolean playsOwnActiveSound() {
        return false;
    }

    /**
     * Returns true if this ability controls NPC movement during ACTIVE phase.
     * When true, AI pathfinding will be blocked during ability execution.
     * Override in abilities that move the NPC (Charge, Dash, Slam, etc.)
     */
    public boolean hasAbilityMovement() {
        return false;
    }

    /**
     * Whether the caster moves itself during the active phase, so a movement lock
     * must not hold it in place then. A teleport moves without driving motion.
     */
    public boolean movesCasterWhileActive() {
        return hasAbilityMovement();
    }

    /**
     * Ticks the active phase may run before the safety timeout ends it.
     * Types that last longer on purpose raise it.
     */
    public int getMaxActiveTicks() {
        return 600;
    }

    /**
     * Returns true if the targeting mode for this ability type is locked and cannot be changed.
     * Most abilities have fixed targeting (e.g., Heal is always SELF, Charge is always AGGRO_TARGET).
     * Override and return false for abilities with flexible targeting.
     */
    public boolean isTargetingModeLocked() {
        return true;
    }

    /**
     * Returns the allowed targeting modes for this ability, or null if all modes are allowed.
     * Override in abilities that only support specific targeting modes.
     */
    public TargetingMode[] getAllowedTargetingModes() {
        return null;
    }

    /**
     * Add field definitions for this ability's GUI.
     * Override in subclasses to add type-specific fields. The list already contains
     * the base fields (General, Target, Effects tabs), so subclasses can also
     * modify, insert into, or remove base fields using {@link FieldDef#insertBefore},
     * {@link FieldDef#insertAfter}, or direct list manipulation.
     * <p>
     * Fields added here without an explicit {@code .tab()} will default to the "Type" tab.
     *
     * @param defs The mutable list of field definitions to add to or modify
     */
    @SideOnly(Side.CLIENT)
    public void getAbilityDefinitions(List<FieldDef> defs) {
    }

    /**
     * Builds and returns all field definitions for this ability's GUI.
     * Base fields (General, Target, Effects) are added first, then
     * {@link #getAbilityDefinitions(List)} is called so subclasses can add
     * type-specific fields and modify any existing fields.
     */
    @SideOnly(Side.CLIENT)
    public final List<FieldDef> getAllDefinitions() {
        List<FieldDef> defs = new ArrayList<>();

        // ── General tab ──────────────────────────────────────────────
        defs.add(FieldDef.stringField("gui.name", this::getName, this::setName)
            .tab("General"));
        defs.add(FieldDef.stringField("gui.displayName", this::getRawDisplayName, this::setDisplayName)
            .tab("General"));
        defs.add(FieldDef.labelField("ability.validFor", () ->
                "\u00A7e" + StatCollector.translateToLocal("ability.userType." + getAllowedBy().name()))
            .tab("General"));
        defs.add(FieldDef.row(
            FieldDef.intField("ability.weight", this::getWeight, this::setWeight).range(1, 1000),
            FieldDef.boolField("gui.enabled", this::isEnabled, this::setEnabled)
        ).tab("General"));
        defs.add(FieldDef.section("ability.section.timing").tab("General"));
        defs.add(FieldDef.intField("ability.windUpTicks", this::getRawWindUpTicks, this::setWindUpTicks)
            .tab("General").range(0, 1000)
            .visibleWhen(() -> !hasWindUpAnimation()));
        defs.add(FieldDef.row(
            FieldDef.intField("ability.windUpTicks", this::getRawWindUpTicks, this::setWindUpTicks).range(0, 1000),
            FieldDef.boolField("ability.syncWindup", this::isSyncWindupWithAnimation, this::setSyncWindupWithAnimation)
                .hover("ability.hover.sync")
        ).tab("General").visibleWhen(() -> hasWindUpAnimation() && !isSyncWindupWithAnimation()));
        defs.add(FieldDef.row(
            FieldDef.labelField("ability.windUpTicks", () -> getWindUpTicks() + "t"),
            FieldDef.boolField("ability.syncWindup", this::isSyncWindupWithAnimation, this::setSyncWindupWithAnimation)
                .hover("ability.hover.sync")
        ).tab("General").visibleWhen(() -> hasWindUpAnimation() && isSyncWindupWithAnimation()));
        defs.add(FieldDef.row(
            FieldDef.intField("ability.cooldownTicks", this::getCooldownTicks, this::setCooldownTicks).range(0, 10000),
            FieldDef.boolField("ability.perAbilityCooldown", this::isPerAbilityCooldown, this::setPerAbilityCooldown)
        ).tab("General"));
        if (allowFreeOnCast()) {
            defs.add(FieldDef.boolField("ability.freeOnCast", this::isFreeOnCast, this::setFreeOnCast)
                .tab("General").hover("ability.hover.freeOnCast"));
        }
        defs.add(FieldDef.section("ability.section.movement").tab("General"));
        defs.add(FieldDef.stringEnumField("ability.lockMovement", LockMode.getDisplayKeys(),
                () -> this.getLockMovement().getDisplayKey(),
                v -> {
                    for (LockMode t : LockMode.values()) {
                        if (t.getDisplayKey().equals(v)) {
                            this.setLockMovement(t);
                            break;
                        }
                    }
                })
            .hover("ability.hover.lockMovement")
            .tab("General"));
        defs.add(FieldDef.row(
            FieldDef.stringEnumField("ability.rotationMode", RotationMode.getDisplayKeys(),
                    () -> this.getRotationMode().getDisplayKey(),
                    v -> {
                        for (RotationMode m : RotationMode.values()) {
                            if (m.getDisplayKey().equals(v)) {
                                this.setRotationMode(m);
                                break;
                            }
                        }
                    })
                .hover("ability.hover.rotationMode"),
            FieldDef.stringEnumField("ability.rotationPhase", getRotationPhaseKeys(),
                    () -> this.getRotationPhase().getDisplayKey(),
                    v -> {
                        for (LockMode t : LockMode.values()) {
                            if (t.getDisplayKey().equals(v)) {
                                this.setRotationPhase(t);
                                break;
                            }
                        }
                    })
                .hover("ability.hover.rotationPhase")
                .visibleWhen(() -> this.rotationMode != RotationMode.FREE)
        ).tab("General"));
        defs.add(FieldDef.floatField("ability.trackSpeed", this::getTrackSpeed, this::setTrackSpeed)
            .range(0.0f, 12.0f)
            .hover("ability.hover.trackSpeed")
            .visibleWhen(() -> this.rotationMode == RotationMode.TRACK)
            .tab("General"));
        defs.add(FieldDef.row(
            FieldDef.boolField("ability.interruptible", this::isInterruptible, this::setInterruptible)
                .hover("ability.hover.interruptible")
                .enabledWhen(() -> !invulnerableMode.invulnerableDuringWindup()),
            FieldDef.intField("ability.dazedTicks", this::getDazedTicks, this::setDazedTicks)
                .range(0, 1000)
                .visibleWhen(() -> isInterruptible() && !invulnerableMode.invulnerableDuringWindup())
        ).tab("General"));
        defs.add(FieldDef.stringEnumField("ability.invulnerable", InvulnerableMode.getDisplayKeys(),
                () -> this.getInvulnerableMode().getDisplayKey(),
                v -> {
                    for (InvulnerableMode mode : InvulnerableMode.values()) {
                        if (mode.getDisplayKey().equals(v)) {
                            this.setInvulnerableMode(mode);
                            break;
                        }
                    }
                })
            .hover("ability.hover.invulnerable")
            .tab("General"));
        defs.add(FieldDef.boolField("ability.ignoreIFrames", this::isIgnoreIFrames, this::setIgnoreIFrames)
            .hover("ability.hover.ignoreIFrames")
            .visibleWhen(this::hasDamage)
            .tab("General"));

        // ── Burst section ────────────────────────────────────────────
        if (allowBurst()) {
            defs.add(FieldDef.section("ability.section.burst").tab("General"));
            defs.add(FieldDef.boolField("ability.burstEnabled", this::isBurstEnabled, this::setBurstEnabled)
                .tab("General"));
            defs.add(FieldDef.row(
                FieldDef.intField("ability.burstAmount", this::getBurstAmount, this::setBurstAmount).range(1, 100),
                FieldDef.intField("ability.burstDelay", this::getBurstDelay, this::setBurstDelay).range(0, 1000)
            ).tab("General").visibleWhen(this::isBurstEnabled));
            defs.add(FieldDef.boolField("ability.burstReplayAnimations", this::isBurstReplayAnimations, this::setBurstReplayAnimations)
                .tab("General").visibleWhen(this::isBurstEnabled)
                .hover("ability.hover.burstReplay"));
            if (allowOverlap()) {
                defs.add(FieldDef.boolField("ability.burstOverlap", this::isBurstOverlap, this::setBurstOverlap)
                    .tab("General").visibleWhen(this::isBurstEnabled)
                    .hover("ability.hover.burstOverlap"));
            }
        }

        // ── Magic section ────────────────────────────────────────────
        if (hasMagic()) {
            defs.add(FieldDef.section("ability.section.magic").tab("General"));

            defs.add(FieldDef.labelField("ability.magic.note", () -> {
                if (magicData.isEmpty()) {
                    return StatCollector.translateToLocal("ability.magic.usesCaster");
                }
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<Integer, MagicEntry> entry : magicData.getMagics().entrySet()) {
                    Magic magic = MagicController.getInstance().getMagic(entry.getKey());
                    if (magic != null) {
                        if (sb.length() > 0) sb.append(", ");
                        sb.append(magic.getDisplayName()).append(": ")
                          .append(Math.round(entry.getValue().split * 100)).append("%");
                    }
                }
                return sb.toString();
            }).tab("General"));

            defs.add(SubGuiAbilityMagic.createMagicField(magicData));
        }

        // ── Target tab ───────────────────────────────────────────────
        defs.add(FieldDef.row(
            FieldDef.intField("ability.minRange", () -> (int) getMinRange(), v -> setMinRange(v)).range(0, 100),
            FieldDef.intField("ability.maxRange", () -> (int) getMaxRange(), v -> setMaxRange(v)).range(1, 100)
        ).tab("Target"));
        if (!isTargetingModeLocked()) {
            TargetingMode[] allowed = getAllowedTargetingModes();
            if (allowed != null && allowed.length > 0) {
                String[] allowedKeys = new String[allowed.length];
                for (int i = 0; i < allowed.length; i++) {
                    allowedKeys[i] = allowed[i].name();
                }
                defs.add(FieldDef.stringEnumField("ability.targetingMode", allowedKeys,
                        () -> this.getTargetingMode().name(),
                        v -> {
                            try {
                                this.setTargetingMode(TargetingMode.valueOf(v));
                            } catch (Exception ignored) {
                            }
                        })
                    .tab("Target").hover("ability.hover.targeting"));
            } else {
                defs.add(FieldDef.enumField("ability.targetingMode", TargetingMode.class,
                        this::getTargetingMode, this::setTargetingMode)
                    .tab("Target").hover("ability.hover.targeting"));
            }
        }

        // ── Effects tab ──────────────────────────────────────────────
        defs.add(FieldDef.section("ability.section.sounds").tab("Effects"));
        defs.add(FieldDef.soundSubGui("ability.windUpSound", this::getWindUpSound, this::setWindUpSound)
            .tab("Effects"));
        defs.add(FieldDef.soundSubGui("ability.activeSound", this::getActiveSound, this::setActiveSound)
            .tab("Effects"));
        defs.add(FieldDef.section("ability.section.animations").tab("Effects"));
        defs.add(FieldDef.animSubGui("ability.windUpAnimation",
                this::getWindUpAnimationId, this::setWindUpAnimationId,
                this::getWindUpAnimationName, this::setWindUpAnimationName)
            .tab("Effects"));
        defs.add(FieldDef.animSubGui("ability.activeAnimation",
                this::getActiveAnimationId, this::setActiveAnimationId,
                this::getActiveAnimationName, this::setActiveAnimationName)
            .tab("Effects"));
        defs.add(FieldDef.animSubGui("ability.dazedAnimation",
                this::getDazedAnimationId, this::setDazedAnimationId,
                this::getDazedAnimationName, this::setDazedAnimationName)
            .tab("Effects"));

        TelegraphType tType = getTelegraphType();
        if (tType != null && tType != TelegraphType.NONE && !hasOwnTelegraphControls()) {
            defs.add(FieldDef.section("ability.section.telegraph").tab("Effects")
                .hover("telegraph." + tType.name().toLowerCase()));
            defs.add(FieldDef.boolField("ability.showTelegraph", this::isShowTelegraph, this::setShowTelegraph)
                .tab("Effects").hover("ability.hover.showTelegraph"));
            defs.add(FieldDef.colorSubGui("ability.windUpColor", this::getWindUpColor, this::setWindUpColor)
                .tab("Effects").visibleWhen(this::isShowTelegraph));
            defs.add(FieldDef.colorSubGui("ability.activeColor", this::getActiveColor, this::setActiveColor)
                .tab("Effects").visibleWhen(this::isShowTelegraph));
        }

        // ── Type-specific fields ─────────────────────────────────────
        int baseSize = defs.size();
        getAbilityDefinitions(defs);
        // Default tab for ability-added fields that don't specify one
        for (int i = baseSize; i < defs.size(); i++) {
            if (defs.get(i).getTab() == null) {
                defs.get(i).tab("Type");
            }
        }

        // ── Icon section (Effects tab) ───────────────────────────
        if (!isNpcInlineEdit()) {
            AbilityIconData icon = AbilityIconData.fromAbility(this);
            java.util.function.BooleanSupplier isCustom = icon::isEnabled;

            defs.add(FieldDef.section("ability.section.icon").tab("Effects"));
            defs.add(FieldDef.boolField("ability.hasIcon", icon::isEnabled, icon::setEnabled)
                .tab("Effects"));
            defs.add(FieldDef.row(
                FieldDef.intField("gui.width", icon::getWidth, icon::setWidth).range(1, 256),
                FieldDef.intField("gui.height", icon::getHeight, icon::setHeight).range(1, 256)
            ).tab("Effects").visibleWhen(isCustom));
            defs.add(FieldDef.floatField("gui.scale", icon::getScale, icon::setScale)
                .tab("Effects").range(0.1f, 10.0f).visibleWhen(isCustom));
            defs.add(FieldDef.intField("ability.icon.layers", icon::getLayerCount, icon::setLayerCount)
                .tab("Effects").range(1, AbilityIconData.MAX_LAYERS).visibleWhen(isCustom));

            addIconLayerFields(defs, icon, 0, isCustom);
            addIconLayerFields(defs, icon, 1, () -> isCustom.getAsBoolean() && icon.getLayerCount() >= 2);
            addIconLayerFields(defs, icon, 2, () -> isCustom.getAsBoolean() && icon.getLayerCount() >= 3);

            // Animation
            defs.add(FieldDef.section("Animation").tab("Effects").visibleWhen(isCustom));
            defs.add(FieldDef.boolField("gui.animated", icon::isAnimated, icon::setAnimated)
                .tab("Effects").visibleWhen(isCustom).hover("gui.animated.hover"));
            defs.add(FieldDef.intField("gui.frameCount", icon::getFrameCount, icon::setFrameCount)
                .tab("Effects").range(1, 256).visibleWhen(() -> isCustom.getAsBoolean() && icon.isAnimated()));
            defs.add(FieldDef.intField("gui.frameTime", icon::getFrameTime, icon::setFrameTime)
                .tab("Effects").range(1, 100).visibleWhen(() -> isCustom.getAsBoolean() && icon.isAnimated()));
        }

        // External field providers (e.g., DBC Addon injecting a "DBC" tab)
        for (IAbilityFieldProvider provider : AbilityController.Instance.getFieldProviders()) {
            provider.addFieldDefinitions(this, defs);
        }

        return defs;
    }

    private void addIconLayerFields(List<FieldDef> defs, AbilityIconData icon, int layerIndex,
                                     java.util.function.BooleanSupplier visible) {
        String sectionLabel = StatCollector.translateToLocal("ability.icon.layer") + " " + (layerIndex + 1);
        defs.add(FieldDef.section(sectionLabel).tab("Effects").visibleWhen(visible));
        defs.add(FieldDef.textureSubGui("gui.texture",
                () -> icon.getLayer(layerIndex).texture,
                t -> icon.setLayerTexture(layerIndex, t))
            .tab("Effects").visibleWhen(visible));
        defs.add(FieldDef.row(
            FieldDef.intField("ability.icon.x",
                () -> icon.getLayer(layerIndex).iconX,
                x -> icon.setLayerIconX(layerIndex, x)).range(0, 4096),
            FieldDef.intField("ability.icon.y",
                () -> icon.getLayer(layerIndex).iconY,
                y -> icon.setLayerIconY(layerIndex, y)).range(0, 4096)
        ).tab("Effects").visibleWhen(visible));
        defs.add(FieldDef.colorSubGui("ability.icon.tint",
                () -> icon.getLayer(layerIndex).tintColor,
                c -> icon.setLayerTintColor(layerIndex, c))
            .tab("Effects").visibleWhen(visible));
    }

    /**
     * Creates the GUI for configuring this ability.
     * Override this method to provide a custom GUI subclass for type-specific settings.
     * <p>
     * Third-party mods can extend SubGuiAbilityConfig and override initTypeTab(),
     * handleTypeButton(), and handleTypeTextField() to provide custom type settings.
     *
     * @param callback The callback to notify when the ability is saved
     * @return A SubGuiAbilityConfig instance (or subclass) for configuring this ability
     */
    @SideOnly(Side.CLIENT)
    public SubGuiAbilityConfig createConfigGui(IAbilityConfigCallback callback) {
        return new SubGuiAbilityConfig(this, callback);
    }

    /**
     * Create a telegraph instance for this ability.
     * Override for custom telegraph shapes.
     *
     * @param caster The caster
     * @param target The target (for position calculation)
     * @return The telegraph instance, or null if no telegraph
     */
    public TelegraphInstance createTelegraph(EntityLivingBase caster, EntityLivingBase target) {
        if (!showTelegraph || telegraphType == TelegraphType.NONE) {
            return null;
        }

        Telegraph telegraph;
        double x, y, z;
        float yaw = caster.rotationYaw;

        // Determine position based on targeting mode
        boolean positionAtCaster = targetingMode == TargetingMode.AOE_SELF ||
            targetingMode == TargetingMode.SELF ||
            telegraphType == TelegraphType.LINE ||
            telegraphType == TelegraphType.CONE;

        if (positionAtCaster) {
            x = caster.posX;
            y = findGroundLevel(caster.worldObj, caster.posX, caster.posY, caster.posZ);
            z = caster.posZ;
        } else if (target != null) {
            x = target.posX;
            y = findGroundLevel(caster.worldObj, target.posX, target.posY, target.posZ);
            z = target.posZ;
        } else {
            x = caster.posX;
            y = findGroundLevel(caster.worldObj, caster.posX, caster.posY, caster.posZ);
            z = caster.posZ;
        }

        // Create telegraph based on type
        switch (telegraphType) {
            case CIRCLE:
                telegraph = Telegraph.circle(getTelegraphRadius());
                break;
            case RING:
                telegraph = Telegraph.ring(getTelegraphRadius(), getTelegraphInnerRadius());
                break;
            case LINE:
                telegraph = Telegraph.line(getTelegraphLength(), getTelegraphWidth());
                break;
            case CONE:
                telegraph = Telegraph.cone(getTelegraphLength(), getTelegraphAngle(), getTelegraphInnerRadius());
                break;
            case POINT:
                telegraph = new Telegraph("", TelegraphType.POINT);
                break;
            case SQUARE:
                telegraph = Telegraph.square(getTelegraphRadius());
                break;
            default:
                return null;
        }

        int windUp = getWindUpTicks();
        telegraph.setDurationTicks(windUp);
        telegraph.setColor(windUpColor);
        telegraph.setWarningColor(activeColor);
        telegraph.setWarningStartTick(Math.max(5, windUp / 4));
        telegraph.setHeightOffset(telegraphHeightOffset);

        TelegraphInstance instance = new TelegraphInstance(telegraph, x, y, z, yaw);
        instance.setCasterEntityId(caster.getEntityId());

        // Set entity to follow based on targeting mode
        if (positionAtCaster) {
            // AOE_SELF abilities: telegraph follows caster during windup
            instance.setEntityIdToFollow(caster.getEntityId());

            // A LINE or CONE strikes the way its caster faces, so it turns with the caster
            if (telegraphType == TelegraphType.LINE || telegraphType == TelegraphType.CONE) {
                instance.setTrackFollowedEntityYaw(true);
            }
        } else if (target != null) {
            // AOE_TARGET abilities: telegraph follows target during windup
            instance.setEntityIdToFollow(target.getEntityId());
        }

        return instance;
    }

    /**
     * As the ability commits, stops a telegraph where it will hit.
     * Override for abilities whose hit still follows the caster.
     *
     * @return true if clients that keep the telegraph must stop it too
     */
    public boolean commitTelegraph(TelegraphInstance telegraph, EntityLivingBase caster, EntityLivingBase target) {
        telegraph.lockPosition();
        return true;
    }

    /**
     * Create all telegraph instances for this ability.
     * Override for abilities that need multiple telegraphs (e.g., zone abilities).
     * Default wraps createTelegraph() in a singleton list.
     */
    public List<TelegraphInstance> createTelegraphs(EntityLivingBase caster, EntityLivingBase target) {
        TelegraphInstance instance = createTelegraph(caster, target);
        if (instance == null) return new ArrayList<>();
        return new ArrayList<>(Collections.singletonList(instance));
    }

    /**
     * Find the ground level at a given position.
     * Searches downward from the given Y to find a solid block.
     * Uses default search range of 3 blocks — if no ground is found,
     * returns slightly below the entity for airborne telegraph placement.
     *
     * @param world  The world
     * @param x      X coordinate
     * @param startY Starting Y coordinate (entity feet position)
     * @param z      Z coordinate
     * @return The Y coordinate of the ground surface, or startY - 0.5 if airborne
     */
    public static double findGroundLevel(World world, double x, double startY, double z) {
        return findGroundLevel(world, x, startY, z, 3);
    }

    /**
     * Find the ground level at a given position with configurable search range.
     * Searches downward from the given Y to find a solid block.
     *
     * @param world         The world
     * @param x             X coordinate
     * @param startY        Starting Y coordinate (entity feet position)
     * @param z             Z coordinate
     * @param maxSearchDown Maximum blocks to search downward
     * @return The Y coordinate of the ground surface, or startY - 0.5 if no ground found
     */
    public static double findGroundLevel(World world, double x, double startY, double z, int maxSearchDown) {
        if (world == null) return startY - 0.5;

        int blockX = (int) Math.floor(x);
        int blockZ = (int) Math.floor(z);
        int startBlockY = (int) Math.floor(startY);

        for (int checkY = startBlockY; checkY >= startBlockY - maxSearchDown && checkY >= 0; checkY--) {
            Block block = world.getBlock(blockX, checkY, blockZ);
            if (block != null && block.getMaterial().isSolid()) {
                return checkY + 1;
            }
        }

        // No ground found within range — place slightly under entity
        return startY - 0.5;
    }

    /**
     * Get the current telegraph instances.
     */
    public List<TelegraphInstance> getTelegraphInstances() {
        return telegraphInstances;
    }

    /**
     * Set the telegraph instances (called by DataAbilities).
     */
    public void setTelegraphInstances(List<TelegraphInstance> instances) {
        this.telegraphInstances = instances != null ? instances : new ArrayList<>();
    }

    // ═══════════════════════════════════════════════════════════════════
    // EXECUTION LOGIC (called by CombatHandler)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Start executing this ability.
     * If windUpTicks is 0, skips WINDUP and goes directly to ACTIVE.
     */
    public void start(EntityLivingBase target) {
        this.currentTick = 0;
        this.currentTarget = target;
        this.executionStartTime = System.currentTimeMillis();
        this.burstIndex = 0;
        this.burstEntities.clear();

        if (getWindUpTicks() <= 0) {
            this.phase = AbilityPhase.ACTIVE;
        } else {
            this.phase = AbilityPhase.WINDUP;
        }
    }

    /**
     * Tick the ability forward. Called every game tick while executing.
     * <p>
     * Normal flow: WINDUP -> ACTIVE -> IDLE
     * Interrupted flow: WINDUP -> DAZED -> IDLE (dazed only on interrupt during WINDUP)
     *
     * @return true if phase changed this tick
     */
    public boolean tick() {
        if (phase == AbilityPhase.IDLE) return false;

        currentTick++;

        switch (phase) {
            case WINDUP:
                if (currentTick >= getWindUpTicks()) {
                    phase = AbilityPhase.ACTIVE;
                    currentTick = 0;
                    return true;
                }
                break;
            case ACTIVE:
                // Abilities control their own completion by calling signalCompletion()
                // No auto-complete - each ability determines when it's done
                break;
            case DAZED:
                // Dazed phase is only entered on interrupt during WINDUP
                // NPC cannot attack during this time
                if (currentTick >= dazedTicks) {
                    phase = AbilityPhase.IDLE;
                    currentTick = 0;
                    return true;
                }
                break;

            case BURST_DELAY:
                // Waiting between burst repetitions - free movement/rotation
                if (currentTick >= burstDelay) {
                    if (burstReplayAnimations && getWindUpTicks() > 0) {
                        phase = AbilityPhase.WINDUP;
                    } else {
                        phase = AbilityPhase.ACTIVE;
                    }
                    currentTick = 0;
                    return true;
                }
                break;
        }
        return false;
    }

    /**
     * Signal that the ability has completed its active phase.
     * Called by abilities when they are done.
     * For example, AbilitySlam calls this when the NPC lands.
     *
     * @return true if phase changed to IDLE
     */
    public boolean signalCompletion() {
        if (phase == AbilityPhase.ACTIVE) {
            // Check if more burst iterations remain
            if (burstEnabled && burstAmount > 0 && burstIndex < burstAmount) {
                // Reset transient state for next burst iteration (e.g., movement direction, hit lists)
                // Does NOT kill entities - they may still be in flight (overlap mode)
                resetForBurst();
                burstIndex++;
                phase = AbilityPhase.BURST_DELAY;
                currentTick = 0;
                return true;
            }

            // Final completion - let burst entities die naturally (don't force-kill)
            burstEntities.clear();
            if (freeOnCast) {
                // Free on Cast: detach entities (let them live independently) instead of killing
                detach();
            } else {
                cleanup();
            }
            phase = AbilityPhase.IDLE;
            currentTick = 0;
            return true;
        }
        return false;
    }

    /**
     * Interrupt this ability. Transitions to DAZED phase if interruptible during WINDUP.
     * Called when NPC takes direct damage during WINDUP.
     */
    public void interrupt() {
        cleanupBurstEntities();
        cleanup();
        if (interruptible && phase == AbilityPhase.WINDUP) {
            // Interrupted during windup - go to dazed state
            phase = AbilityPhase.DAZED;
            currentTick = 0;
        } else {
            // Force stop - go directly to IDLE
            phase = AbilityPhase.IDLE;
            currentTick = 0;
        }
        burstIndex = 0;
        currentTarget = null;
        telegraphInstances.clear();
    }

    /**
     * Cancel this ability (voluntary player action). Goes directly to IDLE, skipping DAZED.
     * Entities are killed via cleanup(). Unlike interrupt(), this never enters DAZED phase.
     */
    public void cancel() {
        cleanupBurstEntities();
        cleanup();
        phase = AbilityPhase.IDLE;
        currentTick = 0;
        burstIndex = 0;
        currentTarget = null;
        telegraphInstances.clear();
    }

    /**
     * Check if executing
     */
    public boolean isExecuting() {
        return phase != AbilityPhase.IDLE;
    }

    /**
     * Check if can be interrupted by this damage source.
     * Only direct physical hits (not magic, fire, or other indirect damage) can interrupt.
     * Interruption only occurs during WINDUP phase (including burst replay windups).
     * BURST_DELAY is not interruptible - only the windup animation itself can be interrupted.
     * For chained abilities, windUpAll controls whether subsequent entries even have a windup.
     *
     * @param source The damage source
     * @return true if the ability should be interrupted
     */
    public boolean canInterrupt(DamageSource source) {
        if (!interruptible || phase != AbilityPhase.WINDUP) {
            return false;
        }
        if (isInvulnerableForCurrentPhase()) {
            return false;
        }

        // Only direct physical hits can interrupt, not magic, fire, or other indirect damage
        if (source == null) {
            return false;
        }

        // Reject indirect damage types
        if (source.isMagicDamage() || source.isFireDamage() || source.isExplosion()) {
            return false;
        }

        // Reject damage without a direct attacker entity
        if (source.getEntity() == null) {
            return false;
        }

        // Direct hit from an entity - can interrupt
        return true;
    }

    /**
     * Reset all execution state (called on combat end, NPC death, target lost, etc.)
     */
    public void reset() {
        cleanupBurstEntities();
        cleanup();
        phase = AbilityPhase.IDLE;
        currentTick = 0;
        burstIndex = 0;
        currentTarget = null;
        telegraphInstances.clear();
        previewMode = false;
        previewEntityHandler = null;
        instanceScript = null;
    }

    /**
     * Cleanup any resources created by this ability.
     * Override this to kill spawned entities, cancel telegraphs, etc.
     * Called when ability ends for any reason (completion, interrupt, reset, NPC death).
     */
    public void cleanup() {
        // Override in subclasses to clean up spawned entities, etc.
    }

    /**
     * Kill all entities tracked during burst overlap and clear the list.
     */
    protected void cleanupBurstEntities() {
        for (Entity e : burstEntities) {
            if (e != null && !e.isDead) {
                killAbilityEntity(e);
            }
        }
        burstEntities.clear();
    }

    // ═══════════════════════════════════════════════════════════════════
    // PREVIEW MODE SUPPORT
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Whether this ability is running in preview mode (GUI preview).
     * When true, abilities should skip damage, effects, sounds, and particles
     * but still run their core logic (entity spawning, movement, timing).
     */
    public boolean isPreview() {
        return previewMode;
    }

    public void setPreviewMode(boolean preview) {
        this.previewMode = preview;
    }

    public void setPreviewEntityHandler(PreviewEntityHandler handler) {
        this.previewEntityHandler = handler;
    }

    /**
     * Spawn an entity during ability execution.
     * In preview mode, routes to PreviewEntityHandler instead of world.spawnEntityInWorld().
     */
    protected void spawnAbilityEntity(Entity entity) {
        if (previewMode && previewEntityHandler != null) {
            previewEntityHandler.onEntitySpawned(entity);
        } else {
            entity.worldObj.spawnEntityInWorld(entity);
            if (!entity.worldObj.isRemote && entity instanceof EntityEnergyProjectile) {
                EventHooks.onEnergyProjectileFired((EntityEnergyProjectile) entity);
            }
        }
        if (burstEnabled && burstOverlap) {
            burstEntities.add(entity);
        }
    }

    /**
     * Kill an entity spawned by this ability.
     * In preview mode, notifies PreviewEntityHandler of removal.
     */
    protected void killAbilityEntity(Entity entity) {
        if (entity == null) return;
        entity.setDead();
        if (previewMode && previewEntityHandler != null) {
            previewEntityHandler.onEntityRemoved(entity);
        }
    }

    /**
     * Maximum duration (in ticks) for preview before auto-stopping.
     * Override in movement abilities that have variable duration.
     * Default: 200 ticks (10 seconds).
     */
    public int getMaxPreviewDuration() {
        return 200;
    }

    // ═══════════════════════════════════════════════════════════════════
    // CONDITION CHECKING
    // ═══════════════════════════════════════════════════════════════════

    public boolean checkConditions(EntityLivingBase caster, EntityLivingBase target) {
        for (AbilityCondition c : conditions) {
            if (!c.getUserType().allowsNpc()) continue;
            Boolean extendedCondition = AbilityController.Instance.fireCheckConditions(c, caster, target);

            if (extendedCondition != null) {
                if (!extendedCondition) return false;
                continue;
            }

            if (!c.check(caster, target)) return false;
        }
        return true;
    }

    /**
     * Check conditions for a player caster, skipping target-requiring conditions.
     */
    public boolean checkConditionsForPlayer(EntityLivingBase caster) {
        for (AbilityCondition c : conditions) {
            if (!c.getUserType().allowsPlayer()) continue;
            if (c.requiresTarget()) continue;
            Boolean extendedCondition = AbilityController.Instance.fireCheckConditionsForPlayer(c, caster);

            if (extendedCondition != null) {
                if (!extendedCondition) return false;
                continue;
            }

            if (!c.check(caster, null)) return false;
        }
        return true;
    }


    // ═══════════════════════════════════════════════════════════════════
    // NBT (config only, execution state is transient)
    // ═══════════════════════════════════════════════════════════════════

    public NBTTagCompound writeNBT(boolean saveScripts) {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("id", id);
        nbt.setString("name", name);
        nbt.setString("displayName", displayName);
        nbt.setString("typeId", typeId);
        nbt.setInteger("weight", weight);
        nbt.setBoolean("enabled", enabled);
        nbt.setString("targetingMode", targetingMode.name());
        nbt.setFloat("minRange", minRange);
        nbt.setFloat("maxRange", maxRange);
        nbt.setInteger("cooldown", cooldownTicks);
        nbt.setInteger("windUp", windUpTicks);
        nbt.setBoolean("syncWindup", syncWindupWithAnimation);
        nbt.setInteger("recovery", dazedTicks);
        nbt.setBoolean("interruptible", interruptible);
        nbt.setInteger("invulnerableMode", invulnerableMode.ordinal());
        nbt.setBoolean("ignoreIFrames", ignoreIFrames);
        nbt.setInteger("lockMovement", lockMovement.ordinal());
        nbt.setInteger("rotationMode", rotationMode.ordinal());
        nbt.setInteger("rotationPhase", rotationPhase.ordinal());
        nbt.setFloat("trackSpeed", trackSpeed);
        nbt.setInteger("windUpColor", windUpColor);
        nbt.setInteger("activeColor", activeColor);
        nbt.setString("windUpSound", windUpSound);
        nbt.setString("activeSound", activeSound);
        nbt.setInteger("windUpAnimationId", windUpAnimationId);
        nbt.setInteger("activeAnimationId", activeAnimationId);
        nbt.setInteger("dazedAnimationId", dazedAnimationId);
        // Resolve current animation names from controller before writing
        nbt.setString("windUpAnimationName", resolveAnimationName(windUpAnimationId, windUpAnimationName));
        nbt.setString("activeAnimationName", resolveAnimationName(activeAnimationId, activeAnimationName));
        nbt.setString("dazedAnimationName", resolveAnimationName(dazedAnimationId, dazedAnimationName));
        nbt.setBoolean("showTelegraph", showTelegraph);
        nbt.setString("telegraphType", telegraphType.name());
        nbt.setFloat("telegraphHeightOffset", telegraphHeightOffset);
        nbt.setTag("customData", (NBTTagCompound) customData.copy());
        TagController.writeTagUUIDs(nbt, "TagUUIDs", tagUUIDs);
        magicData.writeToNBT(nbt);
        nbt.setInteger("allowedBy", allowedBy.ordinal());
        nbt.setBoolean("ignoreCooldown", ignoreCooldown);
        nbt.setBoolean("perAbilityCooldown", perAbilityCooldown);
        nbt.setBoolean("freeOnCast", freeOnCast);

        // Toggle
        nbt.setInteger("toggleStates", toggleStates);
        nbt.setBoolean("hasActiveToggle", hasActiveToggle);
        if (toggleStateLabels != null && toggleStateLabels.length > 0) {
            NBTTagList labelList = new NBTTagList();
            for (String label : toggleStateLabels) {
                labelList.appendTag(new NBTTagString(label != null ? label : ""));
            }
            nbt.setTag("toggleStateLabels", labelList);
        }

        // Burst
        nbt.setBoolean("burstEnabled", burstEnabled);
        nbt.setInteger("burstAmount", burstAmount);
        nbt.setInteger("burstDelay", burstDelay);
        nbt.setBoolean("burstReplayAnimations", burstReplayAnimations);
        nbt.setBoolean("burstOverlap", burstOverlap);

        // Conditions
        NBTTagList condList = new NBTTagList();
        for (AbilityCondition c : conditions) condList.appendTag(c.writeNBT());
        nbt.setTag("conditions", condList);

        // Effects
        NBTTagList effectList = new NBTTagList();
        for (AbilityPotionEffect effect : effects) {
            effectList.appendTag(effect.writeNBT());
        }
        nbt.setTag("effects", effectList);

        // Type-specific
        NBTTagCompound typeNBT = new NBTTagCompound();
        writeTypeNBT(typeNBT);
        nbt.setTag("typeData", typeNBT);

        // Script handler data (matching CustomEffect.writeToNBT pattern)
        if (saveScripts) {
            AbilityScript handler = getScriptHandler();
            if (handler != null) {
                NBTTagCompound scriptData = new NBTTagCompound();
                handler.writeToNBT(scriptData);
                nbt.setTag("ScriptData", scriptData);
            }
        }

        return nbt;
    }

    /** Removes every script a client sent, at any depth; scripts are saved only by the script packets. */
    public static void removeScriptData(NBTTagCompound nbt) {
        nbt.removeTag("ScriptData");
        for (Object key : nbt.func_150296_c()) {
            NBTBase tag = nbt.getTag((String) key);
            if (tag instanceof NBTTagCompound) {
                removeScriptData((NBTTagCompound) tag);
            } else if (tag instanceof NBTTagList && ((NBTTagList) tag).func_150303_d() == 10) {
                NBTTagList list = (NBTTagList) tag;
                for (int i = 0; i < list.tagCount(); i++)
                    removeScriptData(list.getCompoundTagAt(i));
            }
        }
    }

    public void readNBT(NBTTagCompound nbt) {
        id = nbt.getString("id");
        name = nbt.getString("name");
        displayName = nbt.getString("displayName");
        typeId = nbt.getString("typeId");
        weight = nbt.hasKey("weight") ? nbt.getInteger("weight") : 10;
        enabled = nbt.hasKey("enabled") ? nbt.getBoolean("enabled") : true;
        try {
            targetingMode = TargetingMode.valueOf(nbt.getString("targetingMode"));
        } catch (Exception e) {
            targetingMode = TargetingMode.AGGRO_TARGET;
        }
        minRange = nbt.getFloat("minRange");
        maxRange = nbt.getFloat("maxRange");
        cooldownTicks = nbt.getInteger("cooldown");
        windUpTicks = nbt.getInteger("windUp");
        syncWindupWithAnimation = nbt.hasKey("syncWindup") ? nbt.getBoolean("syncWindup") : true;
        dazedTicks = nbt.hasKey("recovery") ? nbt.getInteger("recovery") : 80;
        interruptible = nbt.hasKey("interruptible") ? nbt.getBoolean("interruptible") : true;
        invulnerableMode = nbt.hasKey("invulnerableMode")
            ? InvulnerableMode.fromOrdinal(nbt.getInteger("invulnerableMode"))
            : InvulnerableMode.NONE;
        ignoreIFrames = nbt.hasKey("ignoreIFrames") && nbt.getBoolean("ignoreIFrames");
        lockMovement = LockMode.fromOrdinal(nbt.getInteger("lockMovement"));
        rotationMode = RotationMode.fromOrdinal(nbt.getInteger("rotationMode"));
        rotationPhase = LockMode.fromOrdinal(nbt.getInteger("rotationPhase"));
        trackSpeed = nbt.hasKey("trackSpeed") ? nbt.getFloat("trackSpeed") : 0;
        windUpColor = nbt.hasKey("windUpColor") ? nbt.getInteger("windUpColor") : 0x80FF4400;
        activeColor = nbt.hasKey("activeColor") ? nbt.getInteger("activeColor") : 0xC0FF0000;
        windUpSound = nbt.getString("windUpSound");
        activeSound = nbt.getString("activeSound");
        windUpAnimationId = nbt.getInteger("windUpAnimationId");
        activeAnimationId = nbt.getInteger("activeAnimationId");
        dazedAnimationId = nbt.hasKey("dazedAnimationId") ? nbt.getInteger("dazedAnimationId") : -1;
        windUpAnimationName = nbt.getString("windUpAnimationName");
        activeAnimationName = nbt.getString("activeAnimationName");
        dazedAnimationName = nbt.hasKey("dazedAnimationName") ? nbt.getString("dazedAnimationName") : "Ability_Generic_Dazed";
        showTelegraph = nbt.hasKey("showTelegraph") ? nbt.getBoolean("showTelegraph") : true;
        try {
            telegraphType = TelegraphType.valueOf(nbt.getString("telegraphType"));
        } catch (Exception e) {
            telegraphType = TelegraphType.CIRCLE;
        }
        telegraphHeightOffset = nbt.getFloat("telegraphHeightOffset");
        customData = (NBTTagCompound) nbt.getCompoundTag("customData").copy();
        tagUUIDs = TagController.readTagUUIDs(nbt, "TagUUIDs");
        magicData.readToNBT(nbt);
        allowedBy = UserType.fromOrdinal(nbt.getInteger("allowedBy"));
        ignoreCooldown = nbt.getBoolean("ignoreCooldown");
        perAbilityCooldown = nbt.getBoolean("perAbilityCooldown");
        freeOnCast = nbt.getBoolean("freeOnCast");

        // Toggle
        toggleStates = nbt.getInteger("toggleStates");
        hasActiveToggle = nbt.getBoolean("hasActiveToggle");
        if (nbt.hasKey("toggleStateLabels")) {
            NBTTagList labelList = nbt.getTagList("toggleStateLabels", 8);
            toggleStateLabels = new String[labelList.tagCount()];
            for (int i = 0; i < labelList.tagCount(); i++) {
                String label = labelList.getStringTagAt(i);
                toggleStateLabels[i] = (label != null && !label.isEmpty()) ? label : null;
            }
        } else {
            toggleStateLabels = null;
        }

        // Burst
        burstEnabled = nbt.getBoolean("burstEnabled");
        burstAmount = nbt.getInteger("burstAmount");
        burstDelay = nbt.getInteger("burstDelay");
        burstReplayAnimations = nbt.hasKey("burstReplayAnimations") ? nbt.getBoolean("burstReplayAnimations") : true;
        burstOverlap = nbt.getBoolean("burstOverlap");

        // Conditions
        conditions.clear();
        NBTTagList condList = nbt.getTagList("conditions", 10);
        for (int i = 0; i < condList.tagCount(); i++) {
            AbilityCondition c = AbilityCondition.fromNBT(condList.getCompoundTagAt(i));
            if (c != null) conditions.add(c);
        }

        // Effects
        effects.clear();
        if (nbt.hasKey("effects")) {
            NBTTagList effectList = nbt.getTagList("effects", 10);
            for (int i = 0; i < effectList.tagCount(); i++) {
                AbilityPotionEffect effect = AbilityPotionEffect.fromNBT(effectList.getCompoundTagAt(i));
                if (effect != null && effect.isValid()) {
                    effects.add(effect);
                }
            }
        }

        // Type-specific
        if (nbt.hasKey("typeData")) {
            readTypeNBT(nbt.getCompoundTag("typeData"));
        }

        // Script handler data (matching CustomEffect.readFromNBT pattern)
        // Only create a new handler if one doesn't already exist in the global map,
        // to avoid clobbering a live handler's script state during deepCopy/resolve.
        if (nbt.hasKey("ScriptData", 10)) {
            if (getScriptHandler() == null) {
                AbilityScript handler = new AbilityScript(this.id);
                handler.readFromNBT(nbt.getCompoundTag("ScriptData"));
                setScriptHandler(handler);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    // GETTERS & SETTERS
    // ═══════════════════════════════════════════════════════════════════

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        if (builtIn) {
            this.name = name != null ? name : "";
            return;
        }
        String fallback = (this.name != null && !this.name.isEmpty()) ? this.name : "Ability";
        this.name = FileNameHelper.sanitizeName(name, fallback);
    }

    /**
     * Get the display name for this ability.
     * Returns displayName if set, otherwise falls back to name.
     * Converts &amp; color codes to § for rendering.
     */
    public String getDisplayName() {
        String result = (displayName != null && !displayName.isEmpty())
            ? displayName
            : FileNameHelper.toDisplayName(name);
        return result != null ? result.replaceAll("&([0-9a-fk-or])", "\u00A7$1") : "";
    }

    /**
     * Get the raw display name (may be empty).
     */
    public String getRawDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName != null ? displayName : "";
    }

    public String getTypeId() {
        return typeId;
    }

    public boolean isBuiltIn() {
        return builtIn;
    }

    /**
     * Get the registry key for built-in abilities.
     * Returns null for custom abilities.
     */
    public String getRegistryKey() {
        return registryKey;
    }

    /**
     * Configure this ability as a built-in ability with fixed config.
     * Sets builtIn flag, assigns registry key, id, name, and derives typeId.
     * Call this in the constructor of any ability that should be non-customizable.
     */
    protected void configureAsBuiltIn(String registryKey) {
        this.builtIn = true;
        this.registryKey = registryKey;
        this.id = registryKey;
        this.name = registryKey;
        this.typeId = "ability." + registryKey.replace(':', '.');
    }

    // ═══════════════════════════════════════════════════════════════════
    // DEFAULT ICON
    // ═══════════════════════════════════════════════════════════════════

    public DefaultIconLayer[] getDefaultIconLayers() {
        return defaultIconLayers;
    }

    public int getDefaultIconWidth() {
        return defaultIconWidth;
    }

    public int getDefaultIconHeight() {
        return defaultIconHeight;
    }

    public boolean hasDefaultIcon() {
        return defaultIconLayers != null && defaultIconLayers.length > 0
            && defaultIconLayers[0].texture != null && !defaultIconLayers[0].texture.isEmpty();
    }

    public Ability deepCopy() {
        Ability copy = AbilityController.Instance.fromNBT(this.writeNBT(false));
        if (copy != null)
            copy.playerRequirement = this.playerRequirement;
        return copy;
    }

    @Override
    public boolean isChain() {
        return false;
    }

    @Override
    public IAbilityAction deepCopyAction() {
        return deepCopy();
    }

    public boolean isNpcInlineEdit() {
        return npcInlineEdit;
    }

    public void setNpcInlineEdit(boolean npcInlineEdit) {
        this.npcInlineEdit = npcInlineEdit;
    }

    public int getWeight() {
        return weight;
    }

    public void setWeight(int weight) {
        this.weight = weight;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public TargetingMode getTargetingMode() {
        return targetingMode;
    }

    public void setTargetingMode(TargetingMode targetingMode) {
        this.targetingMode = targetingMode;
    }

    public float getMinRange() {
        return minRange;
    }

    public void setMinRange(float minRange) {
        this.minRange = minRange;
    }

    public float getMaxRange() {
        return maxRange;
    }

    public void setMaxRange(float maxRange) {
        this.maxRange = maxRange;
    }

    public int getCooldownTicks() {
        return cooldownTicks;
    }

    public void setCooldownTicks(int cooldownTicks) {
        this.cooldownTicks = Math.max(0, cooldownTicks);
    }

    public int getWindUpTicks() {
        return calculateWindupFromAnimation();
    }

    public int getRawWindUpTicks() {
        return windUpTicks;
    }

    public void setWindUpTicks(int windUpTicks) {
        this.windUpTicks = Math.max(0, windUpTicks);
    }

    public boolean isSyncWindupWithAnimation() {
        return syncWindupWithAnimation;
    }

    public boolean hasWindUpAnimation() {
        return (windUpAnimationName != null && !windUpAnimationName.isEmpty()) || windUpAnimationId >= 0;
    }

    public void setSyncWindupWithAnimation(boolean syncWindupWithAnimation) {
        this.syncWindupWithAnimation = syncWindupWithAnimation;
    }

    public int getDazedTicks() {
        return dazedTicks;
    }

    public void setDazedTicks(int dazedTicks) {
        this.dazedTicks = Math.max(0, dazedTicks);
    }

    public boolean isInterruptible() {
        return interruptible;
    }

    public void setInterruptible(boolean interruptible) {
        this.interruptible = interruptible;
    }

    public InvulnerableMode getInvulnerableMode() {
        return invulnerableMode;
    }

    public void setInvulnerableMode(InvulnerableMode invulnerableMode) {
        this.invulnerableMode = invulnerableMode != null ? invulnerableMode : InvulnerableMode.NONE;
    }

    public boolean isInvulnerableDuringWindup() {
        return invulnerableMode.invulnerableDuringWindup();
    }

    public boolean isInvulnerableDuringActive() {
        return invulnerableMode.invulnerableDuringActive();
    }

    @Override
    public boolean isIgnoreIFrames() {
        return ignoreIFrames;
    }

    @Override
    public void setIgnoreIFrames(boolean ignore) {
        this.ignoreIFrames = ignore;
    }

    public LockMode getLockMovement() {
        return lockMovement;
    }

    public void setLockMovement(LockMode lockMovement) {
        this.lockMovement = lockMovement;
    }

    public RotationMode getRotationMode() {
        return rotationMode;
    }

    public void setRotationMode(RotationMode rotationMode) {
        this.rotationMode = rotationMode;
    }

    public LockMode getRotationPhase() {
        return rotationPhase;
    }

    public void setRotationPhase(LockMode rotationPhase) {
        this.rotationPhase = rotationPhase;
    }

    public float getTrackSpeed() {
        return trackSpeed;
    }

    public void setTrackSpeed(float trackSpeed) {
        this.trackSpeed = trackSpeed;
    }


    /**
     * API method: Get lock movement type as integer.
     *
     * @return 0=NO, 1=WINDUP, 2=ACTIVE, 3=WINDUP_AND_ACTIVE
     */
    @Override
    public int getLockMovementType() {
        return lockMovement.ordinal();
    }

    /**
     * API method: Set lock movement type from integer.
     *
     * @param type 0=NO, 1=WINDUP, 2=ACTIVE, 3=WINDUP_AND_ACTIVE
     */
    @Override
    public void setLockMovementType(int type) {
        this.lockMovement = LockMode.fromOrdinal(type);
    }

    /**
     * API method: Get rotation mode as integer.
     *
     * @return 0=FREE, 1=LOCKED, 2=TRACK
     */
    @Override
    public int getRotationModeType() {
        return rotationMode.ordinal();
    }

    /**
     * API method: Set rotation mode from integer.
     *
     * @param type 0=FREE, 1=LOCKED, 2=TRACK
     */
    @Override
    public void setRotationModeType(int type) {
        this.rotationMode = RotationMode.fromOrdinal(type);
    }

    /**
     * API method: Get rotation phase as integer.
     *
     * @return 0=NO, 1=WINDUP, 2=ACTIVE, 3=WINDUP_AND_ACTIVE
     */
    @Override
    public int getRotationPhaseType() {
        return rotationPhase.ordinal();
    }

    /**
     * API method: Set rotation phase from integer.
     *
     * @param type 0=NO, 1=WINDUP, 2=ACTIVE, 3=WINDUP_AND_ACTIVE
     */
    @Override
    public void setRotationPhaseType(int type) {
        this.rotationPhase = LockMode.fromOrdinal(type);
    }

    /**
     * API method: Get track speed for TRACK rotation mode (blocks/second).
     * 0 = instant tracking. Comparable to player sprint speed (~5.6 blocks/sec).
     */
    @Override
    public float getTrackSpeedValue() {
        return trackSpeed;
    }

    /**
     * API method: Set track speed for TRACK rotation mode (blocks/second).
     *
     * @param speed 0 = instant tracking. ~4 = dodgeable while sprinting. ~6 = barely undodgeable.
     */
    @Override
    public void setTrackSpeedValue(float speed) {
        this.trackSpeed = Math.max(0, speed);
    }

    /**
     * Check if movement (pathfinding/motion) should be locked during WINDUP phase.
     */
    @Override
    public boolean isMovementLockedDuringWindup() {
        return lockMovement.locksWindup();
    }

    /**
     * Check if movement (pathfinding/motion) should be locked during ACTIVE phase.
     */
    @Override
    public boolean isMovementLockedDuringActive() {
        return lockMovement.locksActive();
    }

    /**
     * Check if rotation (yaw/pitch) should be locked during WINDUP phase.
     */
    @Override
    public boolean isRotationLockedDuringWindup() {
        return rotationMode == RotationMode.LOCKED && rotationPhase.locksWindup();
    }

    /**
     * Check if rotation (yaw/pitch) should be locked during ACTIVE phase.
     */
    @Override
    public boolean isRotationLockedDuringActive() {
        return rotationMode == RotationMode.LOCKED && rotationPhase.locksActive();
    }

    /**
     * Check if movement should be locked during the current phase.
     */
    public boolean isMovementLockedForCurrentPhase() {
        switch (phase) {
            case WINDUP:
                return isMovementLockedDuringWindup();
            case ACTIVE:
                return isMovementLockedDuringActive();
            case BURST_DELAY:
                return false; // Free movement during burst delay
            default:
                return false;
        }
    }

    /**
     * Check if this ability grants invulnerability during its current execution phase.
     */
    public boolean isInvulnerableForCurrentPhase() {
        return invulnerableMode.isInvulnerableInPhase(phase);
    }

    /**
     * Check if this ability grants invulnerability for a specific phase.
     */
    public boolean isInvulnerableForPhase(AbilityPhase phase) {
        return invulnerableMode.isInvulnerableInPhase(phase);
    }

    /**
     * Check if rotation should be locked during the current phase.
     */
    public boolean isRotationLockedForCurrentPhase() {
        switch (phase) {
            case WINDUP:
                return isRotationLockedDuringWindup();
            case ACTIVE:
                return isRotationLockedDuringActive();
            case BURST_DELAY:
                return false; // Free rotation during burst delay
            default:
                return false;
        }
    }

    /**
     * Check if hit scan (force face target) is active during the current phase.
     */
    public boolean isHitScanForCurrentPhase() {
        if (rotationMode != RotationMode.TRACK) return false;
        switch (phase) {
            case WINDUP:
                return rotationPhase.locksWindup();
            case ACTIVE:
                return rotationPhase.locksActive();
            case BURST_DELAY:
                return false; // Free rotation during burst delay
            default:
                return false;
        }
    }

    public int getWindUpColor() {
        return windUpColor;
    }

    public void setWindUpColor(int windUpColor) {
        this.windUpColor = windUpColor;
    }

    public int getActiveColor() {
        return activeColor;
    }

    public void setActiveColor(int activeColor) {
        this.activeColor = activeColor;
    }

    public String getWindUpSound() {
        return windUpSound;
    }

    public void setWindUpSound(String windUpSound) {
        this.windUpSound = windUpSound;
    }

    public String getActiveSound() {
        return activeSound;
    }

    public void setActiveSound(String activeSound) {
        this.activeSound = activeSound;
    }

    /**
     * Resolves the current animation name for a custom animation ID.
     * If the ID refers to a custom animation, looks up the current name from the controller.
     * For built-in animations (id == -1), returns the stored name as-is.
     */
    protected String resolveAnimationName(int animId, String storedName) {
        if (animId >= 0 && AnimationController.Instance != null) {
            Animation anim = (Animation) AnimationController.Instance.get(animId);
            if (anim != null && anim.name != null && !anim.name.isEmpty()) {
                return anim.name;
            }
        }
        return storedName;
    }

    public Animation getWindUpAnimation() {
        if (AnimationController.Instance == null) return null;

        // Custom animation by ID (most reliable, survives renames)
        if (windUpAnimationId >= 0) {
            return (Animation) AnimationController.Instance.get(windUpAnimationId);
        }
        // Built-in animation by name
        if (windUpAnimationName != null && !windUpAnimationName.isEmpty()) {
            return (Animation) AnimationController.Instance.get(windUpAnimationName, true);
        }
        return null;
    }

    public int getWindUpAnimationId() {
        return windUpAnimationId;
    }

    public void setWindUpAnimationId(int windUpAnimationId) {
        this.windUpAnimationId = windUpAnimationId;
    }

    public String getWindUpAnimationName() {
        return windUpAnimationName;
    }

    public void setWindUpAnimationName(String windUpAnimationName) {
        this.windUpAnimationName = windUpAnimationName != null ? windUpAnimationName : "";
    }

    public Animation getActiveAnimation() {
        if (AnimationController.Instance == null) return null;

        // Custom animation by ID (most reliable, survives renames)
        if (activeAnimationId >= 0) {
            return (Animation) AnimationController.Instance.get(activeAnimationId);
        }
        // Built-in animation by name
        if (activeAnimationName != null && !activeAnimationName.isEmpty()) {
            return (Animation) AnimationController.Instance.get(activeAnimationName, true);
        }
        return null;
    }

    public int getActiveAnimationId() {
        return activeAnimationId;
    }

    public void setActiveAnimationId(int activeAnimationId) {
        this.activeAnimationId = activeAnimationId;
    }

    public String getActiveAnimationName() {
        return activeAnimationName;
    }

    public void setActiveAnimationName(String activeAnimationName) {
        this.activeAnimationName = activeAnimationName != null ? activeAnimationName : "";
    }

    public Animation getDazedAnimation() {
        if (AnimationController.Instance == null) return null;

        // Custom animation by ID (most reliable, survives renames)
        if (dazedAnimationId >= 0) {
            return (Animation) AnimationController.Instance.get(dazedAnimationId);
        }
        // Built-in animation by name
        if (dazedAnimationName != null && !dazedAnimationName.isEmpty()) {
            return (Animation) AnimationController.Instance.get(dazedAnimationName, true);
        }
        return null;
    }

    public int getDazedAnimationId() {
        return dazedAnimationId;
    }

    public void setDazedAnimationId(int dazedAnimationId) {
        this.dazedAnimationId = dazedAnimationId;
    }

    public String getDazedAnimationName() {
        return dazedAnimationName;
    }

    public void setDazedAnimationName(String dazedAnimationName) {
        this.dazedAnimationName = dazedAnimationName != null ? dazedAnimationName : "";
    }

    public boolean isShowTelegraph() {
        return showTelegraph;
    }

    public void setShowTelegraph(boolean showTelegraph) {
        this.showTelegraph = showTelegraph;
    }

    public TelegraphType getTelegraphType() {
        return telegraphType;
    }

    public void setTelegraphType(TelegraphType telegraphType) {
        this.telegraphType = telegraphType;
    }

    public float getTelegraphHeightOffset() {
        return telegraphHeightOffset;
    }

    public void setTelegraphHeightOffset(float telegraphHeightOffset) {
        this.telegraphHeightOffset = telegraphHeightOffset;
    }

    public AbilityPhase getPhase() {
        return phase;
    }

    /**
     * Get the damage multiplier applied by the ability itself (e.g. Slam height scaling).
     * Extenders should apply this after their own damage calculation.
     */
    public float getDamageMultiplier() {
        return damageMultiplier;
    }

    public void setDamageMultiplier(float damageMultiplier) {
        this.damageMultiplier = damageMultiplier;
    }

    /**
     * Get the current execution phase as int (0=IDLE, 1=WINDUP, 2=ACTIVE, 3=DAZED).
     * Required for IAbility interface.
     */
    @Override
    public int getPhaseInt() {
        return phase.ordinal();
    }

    public int getCurrentTick() {
        return currentTick;
    }

    public EntityLivingBase getCurrentTarget() {
        return currentTarget;
    }

    public NBTTagCompound getCustomData() {
        return customData;
    }

    public HashSet<UUID> getTagUUIDs() {
        return tagUUIDs;
    }

    public void setTagUUIDs(HashSet<UUID> tagUUIDs) {
        this.tagUUIDs = tagUUIDs;
    }

    public MagicData getMagicData() {
        return magicData;
    }

    /**
     * Resolve magic data for this ability + caster combination.
     * If the ability has its own magic data, use that (override).
     * Otherwise, fall back to the caster's magic data (player or NPC).
     *
     * @return Resolved MagicData, or null if neither has magic
     */
    public MagicData resolveMagicData(EntityLivingBase caster) {
        if (!this.magicData.isEmpty()) {
            return this.magicData;
        }
        if (caster instanceof EntityPlayer) {
            PlayerData data = PlayerData.get((EntityPlayer) caster);
            if (data != null && data.magicData != null && !data.magicData.isEmpty()) {
                return data.magicData;
            }
        } else if (caster instanceof EntityNPCInterface) {
            EntityNPCInterface npc = (EntityNPCInterface) caster;
            if (npc.stats != null && npc.stats.magicData != null && !npc.stats.magicData.isEmpty()) {
                return npc.stats.magicData;
            }
        }
        return null;
    }

    public List<AbilityCondition> getConditions() {
        return conditions;
    }

    public void addCondition(AbilityCondition c) {
        conditions.add(c);
    }

    public UserType getAllowedBy() {
        return allowedBy;
    }

    public void setAllowedBy(UserType allowedBy) {
        this.allowedBy = allowedBy;
    }

    public Predicate<EntityPlayer> getPlayerRequirement() {
        return playerRequirement;
    }

    public void setPlayerRequirement(Predicate<EntityPlayer> requirement) {
        this.playerRequirement = requirement;
    }

    /**
     * Check if this ability is available for the given player.
     * Returns true if no requirement is set, or if the requirement predicate passes.
     */
    public boolean isAvailableFor(EntityPlayer player) {
        return playerRequirement == null || playerRequirement.test(player);
    }

    public boolean isIgnoreCooldown() {
        return ignoreCooldown;
    }

    public void setIgnoreCooldown(boolean ignoreCooldown) {
        this.ignoreCooldown = ignoreCooldown;
    }

    public boolean isPerAbilityCooldown() {
        return perAbilityCooldown;
    }

    public void setPerAbilityCooldown(boolean perAbilityCooldown) {
        this.perAbilityCooldown = perAbilityCooldown;
    }

    public boolean isFreeOnCast() {
        return freeOnCast;
    }

    public void setFreeOnCast(boolean freeOnCast) {
        this.freeOnCast = freeOnCast;
    }

    public boolean isToggleable() {
        return toggleStates > 0;
    }

    public int getToggleStates() {
        return toggleStates;
    }

    public void setToggleStates(int toggleStates) {
        this.toggleStates = Math.max(0, toggleStates);
    }

    public boolean hasActiveToggle() {
        return hasActiveToggle;
    }

    public void setHasActiveToggle(boolean hasActiveToggle) {
        this.hasActiveToggle = hasActiveToggle;
    }

    /**
     * Get the display label for a specific toggle state.
     * @param state 1-based state index
     * @return the label, or null if none set
     */
    public String getToggleStateLabel(int state) {
        if (toggleStateLabels != null && state >= 1 && state <= toggleStateLabels.length) {
            return toggleStateLabels[state - 1];
        }
        return null;
    }

    /**
     * Set display labels for toggle states (1-indexed).
     * @param labels one label per state, null entries allowed
     */
    public void setToggleStateLabels(String... labels) {
        this.toggleStateLabels = (labels != null && labels.length > 0) ? labels : null;
    }

    public List<AbilityPotionEffect> getEffects() {
        return effects;
    }

    public void setEffects(List<AbilityPotionEffect> effects) {
        this.effects = effects != null ? effects : new ArrayList<>();
    }

    public void addEffect(AbilityPotionEffect effect) {
        if (effect != null && effect.isValid()) {
            effects.add(effect);
        }
    }

    public void clearEffects() {
        effects.clear();
    }

    // Burst getters/setters

    public boolean isBurstEnabled() {
        return burstEnabled;
    }

    public void setBurstEnabled(boolean burstEnabled) {
        this.burstEnabled = burstEnabled;
    }

    public int getBurstAmount() {
        return burstAmount;
    }

    public void setBurstAmount(int burstAmount) {
        this.burstAmount = Math.max(0, burstAmount);
    }

    public int getBurstDelay() {
        return burstDelay;
    }

    public void setBurstDelay(int burstDelay) {
        this.burstDelay = Math.max(0, burstDelay);
    }

    public boolean isBurstReplayAnimations() {
        return burstReplayAnimations;
    }

    public void setBurstReplayAnimations(boolean burstReplayAnimations) {
        this.burstReplayAnimations = burstReplayAnimations;
    }

    public boolean isBurstOverlap() {
        return burstOverlap;
    }

    public void setBurstOverlap(boolean burstOverlap) {
        this.burstOverlap = burstOverlap;
    }

    public int getBurstIndex() {
        return burstIndex;
    }

    /**
     * Get display keys for rotation phase dropdown (excludes "None" since mode=FREE handles that).
     */
    private static String[] getRotationPhaseKeys() {
        return new String[]{
            "ability.lockMove.windup",
            "ability.lockMove.active",
            "ability.lockMove.both"
        };
    }

    // ═══════════════════════════════════════════════════════════════════
    // WINDUP DURATION CALCULATION
    // ═══════════════════════════════════════════════════════════════════

    private int calculateWindupFromAnimation() {
        if (!syncWindupWithAnimation) {
            return windUpTicks;
        }

        if (AnimationController.Instance == null) {
            return this.windUpTicks;
        }

        Animation animation = null;
        // Custom animation by ID (most reliable, survives renames)
        if (windUpAnimationId >= 0) {
            animation = (Animation) AnimationController.Instance.get(windUpAnimationId);
        }
        // Built-in animation by name
        else if (windUpAnimationName != null && !windUpAnimationName.isEmpty()) {
            animation = (Animation) AnimationController.Instance.get(windUpAnimationName, true);
        }

        if (animation == null || animation.frames.isEmpty()) {
            return this.windUpTicks;
        }

        // Calculate total duration by summing all frame durations
        int totalDuration = 0;
        for (Frame frame : animation.frames) {
            totalDuration += frame.getDuration();
        }

        // Return total duration
        return totalDuration;
    }

    // ═══════════════════════════════════════════════════════════════════
    // MOVEMENT COLLISION UTILITY
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Check if a caster's movement in a given direction is blocked by walls/blocks.
     * Used by Charge and Dash abilities to detect wall collision.
     *
     * @param caster The entity moving
     * @param dirX   X component of normalized movement direction
     * @param dirZ   Z component of normalized movement direction
     * @param speed  Movement speed (blocks per tick)
     * @return true if movement is blocked
     */
    protected static boolean isMovementBlocked(EntityLivingBase caster, double dirX, double dirZ, double speed) {
        double nextX = dirX * speed;
        double nextZ = dirZ * speed;
        AxisAlignedBB nextBox = caster.boundingBox.copy().offset(nextX, 0, nextZ);
        double stepThreshold = nextBox.minY + Math.max(caster.stepHeight, 0.5);

        int x1 = (int) Math.floor(nextBox.minX);
        int x2 = (int) Math.floor(nextBox.maxX + 1.0);
        int y1 = (int) Math.floor(nextBox.minY) - 1;
        int y2 = (int) Math.floor(nextBox.maxY + 1.0);
        int z1 = (int) Math.floor(nextBox.minZ);
        int z2 = (int) Math.floor(nextBox.maxZ + 1.0);

        java.util.ArrayList<AxisAlignedBB> collisionBoxes = new java.util.ArrayList<>();
        for (int bx = x1; bx < x2; bx++) {
            for (int bz = z1; bz < z2; bz++) {
                for (int by = y1; by < y2; by++) {
                    Block block = caster.worldObj.getBlock(bx, by, bz);
                    if (!block.getMaterial().blocksMovement()) continue;
                    collisionBoxes.clear();
                    block.addCollisionBoxesToList(caster.worldObj, bx, by, bz, nextBox, collisionBoxes, caster);
                    for (AxisAlignedBB box : collisionBoxes) {
                        if (box.maxY > stepThreshold) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * How far a body goes that way, stepping up as it walks, before a block it cannot step onto.
     *
     * @param speed how far it goes each tick; what it cannot step onto in one tick stops it
     * @return the open distance, at most the one asked for
     */
    public static double openDistance(EntityLivingBase walker, double dirX, double dirZ, double distance, double speed) {
        if (walker.worldObj == null || walker.boundingBox == null) return distance;
        double stride = Math.max(0.1, speed);
        double stepHeight = Math.max(walker.stepHeight, 0.5);
        AxisAlignedBB box = walker.boundingBox.copy();
        for (double gone = 0; gone < distance; gone += stride) {
            double stepped = Math.min(stride, distance - gone);
            box.offset(dirX * stepped, 0, dirZ * stepped);
            double floor = box.minY;
            java.util.List<?> blocks = walker.worldObj.func_147461_a(box);
            for (Object each : blocks) {
                double top = ((AxisAlignedBB) each).maxY;
                if (top > box.minY + stepHeight) return gone;
                floor = Math.max(floor, top);
            }
            box.offset(0, floor - box.minY, 0);
        }
        return distance;
    }

    /**
     * Check if a caster's movement in a given direction is blocked by a solid enemy barrier.
     * Tests a short segment from the caster's current position along the movement direction
     * against all active dome and panel barriers.
     *
     * @return true if a solid enemy barrier blocks the movement
     */
    protected static boolean isMovementBlockedByBarrier(EntityLivingBase caster, double dirX, double dirZ, double speed) {
        if (caster.worldObj == null) return false;

        double nextX = caster.posX + dirX * speed;
        double nextZ = caster.posZ + dirZ * speed;
        double eyeY = caster.posY + caster.getEyeHeight() * 0.5;

        java.util.List<EntityEnergyBarrier> barriers = EntityEnergyBarrier.getActiveBarriers(caster.worldObj);
        for (EntityEnergyBarrier barrier : barriers) {
            if (barrier.isDead || barrier.isCharging()) continue;
            if (!barrier.getBarrierData().solid) continue;

            // Skip barriers owned by or allied to the caster
            if (barrier.getOwnerEntityId() == caster.getEntityId()) continue;
            Entity barrierOwner = barrier.getOwnerEntity();
            if (barrierOwner instanceof EntityLivingBase) {
                if (AbilityTargetHelper.isAlly(caster, (EntityLivingBase) barrierOwner)) continue;
            }

            if (barrier instanceof EntityEnergyDome) {
                EntityEnergyDome dome = (EntityEnergyDome) barrier;
                float radius = dome.getDomeRadius();

                // Check if the movement segment crosses the dome boundary (either direction)
                double ocX = caster.posX - dome.posX;
                double ocY = eyeY - dome.posY;
                double ocZ = caster.posZ - dome.posZ;

                double rdX = nextX - caster.posX;
                double rdZ = nextZ - caster.posZ;
                double a = rdX * rdX + rdZ * rdZ;
                double b = 2.0 * (ocX * rdX + ocZ * rdZ);
                double c = ocX * ocX + ocZ * ocZ - (double) radius * radius;
                double discriminant = b * b - 4.0 * a * c;
                if (discriminant < 0 || a < 1e-10) continue;
                double sqrtD = Math.sqrt(discriminant);
                double t1 = (-b - sqrtD) / (2.0 * a);
                double t2 = (-b + sqrtD) / (2.0 * a);
                if ((t1 >= 0.0 && t1 <= 1.0) || (t2 >= 0.0 && t2 <= 1.0)) return true;
            } else if (barrier instanceof EntityEnergyPanel) {
                EntityEnergyPanel panel = (EntityEnergyPanel) barrier;
                float halfW = panel.getPanelData().getPanelWidth() * 0.5f;
                float halfH = panel.getPanelData().getPanelHeight() * 0.5f;
                float yawRad = (float) Math.toRadians(panel.getPanelYaw());
                double normalX = -Math.sin(yawRad);
                double normalZ = Math.cos(yawRad);
                double cos = Math.cos(yawRad);
                double sin = Math.sin(yawRad);

                double relX = caster.posX - panel.posX;
                double relZ = caster.posZ - panel.posZ;
                double prevDist = relX * normalX + relZ * normalZ;

                double relNX = nextX - panel.posX;
                double relNZ = nextZ - panel.posZ;
                double currDist = relNX * normalX + relNZ * normalZ;

                // Check if segment crosses the panel plane
                if (prevDist * currDist > 0) continue;

                double rayDirX = nextX - caster.posX;
                double rayDirZ = nextZ - caster.posZ;
                double denom = rayDirX * normalX + rayDirZ * normalZ;
                if (Math.abs(denom) < 1e-10) continue;

                double t = -prevDist / denom;
                if (t < 0.0 || t > 1.0) continue;

                double hitX = caster.posX + rayDirX * t;
                double hitZ = caster.posZ + rayDirZ * t;

                double localRight = (hitX - panel.posX) * cos + (hitZ - panel.posZ) * sin;
                if (Math.abs(localRight) > halfW) continue;
                double localY = eyeY - panel.posY;
                if (Math.abs(localY) > halfH) continue;

                return true;
            }
        }
        return false;
    }

    // ═══════════════════════════════════════════════════════════════════
    // LINE-OF-SIGHT UTILITIES
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Check if there is a clear line of sight (no solid blocks) between caster and target.
     * Raycasts from caster's eye position to target's body center.
     *
     * @return true if there IS line of sight (no blocks in the way)
     */
    public static boolean hasLineOfSight(World world, EntityLivingBase caster, EntityLivingBase target) {
        Vec3 start = Vec3.createVectorHelper(caster.posX, caster.posY + caster.getEyeHeight(), caster.posZ);
        Vec3 end = Vec3.createVectorHelper(target.posX, target.posY + target.height * 0.5, target.posZ);
        MovingObjectPosition result = world.rayTraceBlocks(start, end);
        return result == null;
    }

    /**
     * Check if an enemy barrier (dome or panel) blocks the line between caster and target.
     * Barriers owned by the caster or allies of the caster are not considered blocking.
     *
     * @return true if an enemy barrier blocks the attack
     */
    @SuppressWarnings("unchecked")
    public static boolean isBlockedByBarrier(World world, EntityLivingBase caster, EntityLivingBase target) {
        // Barrier entities have tiny Minecraft bounding boxes (1x1 for domes, 0.5x0.5 for panels)
        // but their actual collision geometry extends up to MAX_ENTITY_RADIUS (50) blocks.
        // Must expand search to match EntityEnergyProjectile.checkBarrierCollision() pattern.
        double searchRange = 55.0; // MAX_ENTITY_RADIUS(50) + 5
        double minX = Math.min(caster.posX, target.posX) - searchRange;
        double minY = Math.min(caster.posY, target.posY) - searchRange;
        double minZ = Math.min(caster.posZ, target.posZ) - searchRange;
        double maxX = Math.max(caster.posX, target.posX) + searchRange;
        double maxY = Math.max(caster.posY, target.posY) + searchRange;
        double maxZ = Math.max(caster.posZ, target.posZ) + searchRange;

        AxisAlignedBB searchBox = AxisAlignedBB.getBoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
        List<EntityEnergyBarrier> barriers = world.getEntitiesWithinAABB(EntityEnergyBarrier.class, searchBox);

        for (EntityEnergyBarrier barrier : barriers) {
            if (barrier.isDead) continue;
            if (barrier.isCharging()) continue;

            // Skip barriers owned by caster or allies
            if (barrier.getOwnerEntityId() == caster.getEntityId()) continue;
            Entity barrierOwner = barrier.getOwnerEntity();
            if (barrierOwner instanceof EntityLivingBase) {
                if (AbilityTargetHelper.isAlly(caster, (EntityLivingBase) barrierOwner)) continue;
            }

            if (barrier instanceof EntityEnergyDome) {
                if (isDomeBlocking((EntityEnergyDome) barrier, caster, target)) return true;
            } else if (barrier instanceof EntityEnergyPanel) {
                if (isPanelBlocking((EntityEnergyPanel) barrier, caster, target)) return true;
            }
        }

        return false;
    }

    /**
     * Check if a dome blocks an attack from caster to target.
     * Blocks when caster is outside and target is inside the dome.
     */
    private static boolean isDomeBlocking(EntityEnergyDome dome, EntityLivingBase caster, EntityLivingBase target) {
        float radius = dome.getDomeRadius();

        double cdx = caster.posX - dome.posX;
        double cdy = (caster.posY + caster.getEyeHeight()) - dome.posY;
        double cdz = caster.posZ - dome.posZ;
        double casterDist = Math.sqrt(cdx * cdx + cdy * cdy + cdz * cdz);

        double tdx = target.posX - dome.posX;
        double tdy = (target.posY + target.height * 0.5) - dome.posY;
        double tdz = target.posZ - dome.posZ;
        double targetDist = Math.sqrt(tdx * tdx + tdy * tdy + tdz * tdz);

        // Block when caster is outside and target is inside
        return casterDist > radius && targetDist < radius;
    }

    /**
     * Check if a panel blocks an attack from caster to target.
     * Checks if the line from caster to target crosses through the panel bounds.
     */
    private static boolean isPanelBlocking(EntityEnergyPanel panel, EntityLivingBase caster, EntityLivingBase target) {
        float halfW = panel.getPanelData().panelWidth * 0.5f;
        float halfH = panel.getPanelData().panelHeight * 0.5f;

        // Panel normal direction
        float yawRad = (float) Math.toRadians(panel.getPanelYaw());
        double normalX = -Math.sin(yawRad);
        double normalZ = Math.cos(yawRad);

        // Line from caster to target
        double startX = caster.posX;
        double startY = caster.posY + caster.getEyeHeight();
        double startZ = caster.posZ;
        double dx = target.posX - startX;
        double dy = (target.posY + target.height * 0.5) - startY;
        double dz = target.posZ - startZ;

        // Dot product of line direction with panel normal
        double denom = dx * normalX + dz * normalZ;
        if (Math.abs(denom) < 0.0001) return false; // Line parallel to panel

        // Parameter t where line crosses panel plane
        double relX = panel.posX - startX;
        double relZ = panel.posZ - startZ;
        double t = (relX * normalX + relZ * normalZ) / denom;

        if (t < 0 || t > 1) return false; // Intersection outside the line segment

        // Calculate intersection point
        double hitX = startX + dx * t;
        double hitY = startY + dy * t;
        double hitZ = startZ + dz * t;

        // Transform to panel local space (right axis)
        double cos = Math.cos(yawRad);
        double sin = Math.sin(yawRad);
        double localRight = (hitX - panel.posX) * cos + (hitZ - panel.posZ) * sin;
        double localUp = hitY - panel.posY;

        // Check bounds
        return Math.abs(localRight) <= halfW && Math.abs(localUp) <= halfH;
    }

    // ═══════════════════════════════════════════════════════════════════
    // IAbility API METHODS
    // ═══════════════════════════════════════════════════════════════════

    @Override
    public int getAllowedByType() {
        return allowedBy.ordinal();
    }

    @Override
    public void setAllowedByType(int type) {
        this.allowedBy = UserType.fromOrdinal(type);
    }

    @Override
    public INbt getNbt() {
        return NpcAPI.Instance().getINbt(writeNBT(false));
    }

    @Override
    public void setNbt(INbt nbt) {
        readNBT(nbt.getMCNBT());
    }

    // ═══════════════════════════════════════════════════════════════════
    // SCRIPT HANDLER
    // ═══════════════════════════════════════════════════════════════════

    public AbilityScript getScriptHandler() {
        if (this.id == null || this.id.isEmpty()) return null;
        return AbilityController.Instance.abilityScriptHandlers.get(this.id);
    }

    public void setScriptHandler(AbilityScript handler) {
        if (this.id == null || this.id.isEmpty()) return;
        AbilityController.Instance.abilityScriptHandlers.put(this.id, handler);
    }

    public AbilityScript getOrCreateScriptHandler() {
        if (this.id == null || this.id.isEmpty()) return null;
        AbilityScript handler = getScriptHandler();
        if (handler == null) {
            handler = new AbilityScript(this.id);
            AbilityController.Instance.abilityScriptHandlers.put(this.id, handler);
        }
        return handler;
    }

    /**
     * Get or create a per-instance script handler for this ability execution.
     * Shares the template's engine but creates isolated Bindings for variable state.
     * Returns null if no script is configured on the template.
     */
    public AbilityScript getOrCreateInstanceScript() {
        if (instanceScript != null) return instanceScript;

        AbilityScript template = getScriptHandler();
        if (template == null || !template.getEnabled() || template.container == null) return null;

        instanceScript = new AbilityScript(this.id);
        instanceScript.setLanguage(template.getLanguage());
        instanceScript.setEnabled(true);

        IScriptUnit clone = template.container.createInstanceScope(instanceScript);
        instanceScript.addScriptUnit(clone);

        return instanceScript;
    }
}
