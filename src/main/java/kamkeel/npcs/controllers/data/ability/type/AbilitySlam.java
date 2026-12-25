package kamkeel.npcs.controllers.data.ability.type;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import kamkeel.npcs.controllers.data.ability.Ability;
import kamkeel.npcs.controllers.data.ability.enums.LockMode;
import kamkeel.npcs.controllers.data.ability.util.AbilityTargetHelper;
import kamkeel.npcs.controllers.data.ability.enums.TargetFilter;
import kamkeel.npcs.controllers.data.ability.enums.TargetingMode;
import kamkeel.npcs.controllers.data.ability.gui.AbilityFieldDefs;
import kamkeel.npcs.controllers.data.telegraph.Telegraph;
import kamkeel.npcs.controllers.data.telegraph.TelegraphInstance;
import kamkeel.npcs.controllers.data.telegraph.TelegraphType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.util.DamageSource;
import net.minecraft.world.World;
import noppes.npcs.api.ability.type.IAbilitySlam;
import noppes.npcs.client.gui.builder.FieldDef;
import noppes.npcs.entity.EntityNPCInterface;

import java.util.Arrays;
import java.util.List;

/**
 * Slam ability: NPC leaps toward target in an arc and slams down, dealing AOE damage on landing.
 * <p>
 * Phases:
 * - WINDUP: NPC prepares to leap, telegraph shows landing zone
 * - ACTIVE: NPC is in the air, traveling in arc toward destination
 * - Landing: When NPC hits ground, deal AOE damage
 * - RECOVERY: Landing recovery animation
 */
public class AbilitySlam extends Ability implements IAbilitySlam {

    // Type-specific config
    private float damage = 10.0f;
    private float radius = 5.0f;
    private float knockbackStrength = 1.5f;
    private float leapSpeed = 1.0f;
    private float leapHeight = 4.0f;

    /**
     * Grace period (in active ticks) before landing detection activates.
     * Players need more time because:
     * - Server sets motionY and sends S12 velocity packet to client
     * - Client receives S12 and starts moving upward
     * - Client sends C03 position packet back to server with onGround=false
     * Until the round trip completes, the server's player.onGround (from stale C03)
     * remains true, which would falsely trigger landing detection.
     */
    private static final int PLAYER_LANDING_GRACE_TICKS = 10;
    private static final int NPC_LANDING_GRACE_TICKS = 3;

    /** What the air leaves of a body's sideways speed each tick. */
    private static final double AIR_DRAG = 0.91;

    /** What the ground leaves of it on the tick a player's client takes off from it. */
    private static final double GROUND_DRAG = 0.91 * 0.6;

    // Runtime state
    private transient double targetX, targetY, targetZ;
    private transient double startY;       // Y position at launch for rise detection
    private transient boolean hasLaunched = false;
    private transient boolean hasLanded = false;
    private transient boolean hasRisen = false; // Whether entity has risen above launch position
    private transient int airTicks = 0;
    private transient int maxAirTicks = 60; // Timeout to prevent stuck in air
    private transient boolean airSlam = false;   // True when slam initiated while already in the air
    private transient double airSlamStartY = 0;   // Start height for air-slam damage scaling
    private transient boolean wasFlying = false;  // Restore player flight after air slam
    private transient double peakY = 0;            // Maximum Y position during arc (for height scaling)

    public AbilitySlam() {
        this.typeId = "ability.cnpc.slam";
        this.name = "Slam";
        this.targetingMode = TargetingMode.AOE_SELF; // Can also be AOE_TARGET to leap to target
        this.windUpTicks = 30;
        this.cooldownTicks = 0;
        this.lockMovement = LockMode.WINDUP;
        this.minRange = 2.0f;
        this.maxRange = 15.0f;
        this.telegraphType = TelegraphType.CIRCLE;
        this.windUpSound = "mob.irongolem.throw";
        this.activeSound = "";
        // Default built-in animations
        this.windUpAnimationName = "Ability_Slam_Windup";
        this.activeAnimationName = "Ability_Slam_Active";
        this.defaultIconLayers = new DefaultIconLayer[]{
            new DefaultIconLayer("customnpcs:textures/gui/ability/slam.png")
        };
    }

    /**
     * Slam can be AOE_SELF (jump in place) or AOE_TARGET (leap to target).
     */
    @Override
    public boolean isTargetingModeLocked() {
        return false;
    }

    @Override
    public TargetingMode[] getAllowedTargetingModes() {
        return new TargetingMode[]{TargetingMode.AOE_SELF, TargetingMode.AOE_TARGET};
    }

    @Override
    public boolean hasAbilityMovement() {
        return true; // This ability moves the NPC
    }

    @Override
    public void onWindUpTick(EntityLivingBase caster, EntityLivingBase target, int tick) {
        if (isPlayerCaster(caster)) {
            // Player: update target along look direction during windup
            if (targetingMode == TargetingMode.AOE_SELF) {
                targetX = caster.posX;
                targetY = caster.posY;
                targetZ = caster.posZ;
            } else {
                float yawRad = (float) Math.toRadians(caster.rotationYaw);
                double dirX = -Math.sin(yawRad);
                double dirZ = Math.cos(yawRad);
                double launchDist = Math.max(4.0, maxRange * 0.5);
                targetX = caster.posX + dirX * launchDist;
                targetY = caster.posY;
                targetZ = caster.posZ + dirZ * launchDist;
            }
        } else {
            // NPC: update target position during windup for telegraph tracking
            if (targetingMode == TargetingMode.AOE_SELF) {
                targetX = caster.posX;
                targetY = caster.posY;
                targetZ = caster.posZ;
            } else if (targetingMode == TargetingMode.AOE_TARGET && target != null && !target.isDead) {
                targetX = target.posX;
                targetY = findGroundLevel(caster.worldObj, target.posX, target.posY, target.posZ, 64);
                targetZ = target.posZ;
            }
        }
    }

    @Override
    public void onExecute(EntityLivingBase caster, EntityLivingBase target) {
        hasLaunched = false;
        hasLanded = false;
        hasRisen = false;
        airTicks = 0;
        startY = caster.posY;
        peakY = caster.posY;
        caster.fallDistance = 0;

        if (isPlayerCaster(caster)) {
            executePlayerSlam(caster);
        } else {
            executeNpcSlam(caster, target);
        }
    }

    /**
     * NPC slam: Lock destination based on targeting mode, then launch in a ballistic arc toward it.
     */
    private void executeNpcSlam(EntityLivingBase caster, EntityLivingBase target) {
        if (targetingMode == TargetingMode.AOE_SELF) {
            targetX = caster.posX;
            targetY = caster.posY;
            targetZ = caster.posZ;
        } else if (targetingMode == TargetingMode.AOE_TARGET && target != null && !target.isDead) {
            targetX = target.posX;
            targetY = findGroundLevel(caster.worldObj, target.posX, target.posY, target.posZ, 64);
            targetZ = target.posZ;
        } else {
            targetX = caster.posX;
            targetY = caster.posY;
            targetZ = caster.posZ;
        }
        launchTowardTarget(caster);
    }

    /**
     * Player slam: behavior depends on whether the player is on the ground or in the air.
     * <p>
     * On ground: Launch in look direction using ballistic arc, full damage on landing.
     * In air: Slam straight down from current height, damage scales with fall distance.
     * Works regardless of flying state — position is forced downward each tick.
     */
    private void executePlayerSlam(EntityLivingBase caster) {
        // Determine if this qualifies as an air slam (at least 3 blocks above ground)
        boolean isAirborne = !caster.onGround;
        boolean highEnoughForAirSlam = false;

        if (isAirborne) {
            double groundY = findGroundLevel(caster.worldObj, caster.posX, caster.posY, caster.posZ, 64);
            highEnoughForAirSlam = (caster.posY - groundY) >= TelegraphInstance.DROPS_FROM;
        }

        if (isAirborne && highEnoughForAirSlam) {
            // Air slam: player is already airborne (flying, falling, jumping) and high enough
            airSlam = true;
            airSlamStartY = caster.posY;
            targetX = caster.posX;
            targetY = caster.posY;
            targetZ = caster.posZ;

            // If the player is flying, temporarily disable it so gravity/velocity apply normally.
            if (caster instanceof EntityPlayerMP) {
                EntityPlayerMP mp = (EntityPlayerMP) caster;
                wasFlying = mp.capabilities.isFlying;
                if (wasFlying) {
                    mp.capabilities.isFlying = false;
                    mp.sendPlayerAbilities();
                }
            }

            hasLaunched = true;
            hasRisen = true; // Skip rise detection — we're already above ground

            // Start descent smoothly; physics/collision handles exact landing surface.
            // Only damp horizontal drift when movement is locked during ACTIVE.
            if (isMovementLockedDuringActive()) {
                caster.motionX *= 0.25;
                caster.motionZ *= 0.25;
            }
            caster.motionY = Math.min(caster.motionY, -0.2);

            if (!isPreview()) {
                if (caster instanceof EntityPlayerMP) {
                    ((EntityPlayerMP) caster).playerNetServerHandler.sendPacket(
                        new S12PacketEntityVelocity(caster));
                } else {
                    caster.velocityChanged = true;
                }
                caster.worldObj.playSoundAtEntity(caster, "mob.irongolem.throw", 0.8f, 0.8f);
            }
        } else {
            // Ground slam: normal ballistic arc (also used when airborne but not high enough)
            airSlam = false;
            airSlamStartY = 0;
            wasFlying = false;

            if (targetingMode == TargetingMode.AOE_SELF) {
                // Self-targeted: jump in place, where the windup telegraph was drawn
                targetX = caster.posX;
                targetY = caster.posY;
                targetZ = caster.posZ;
            } else {
                // Calculate target position along player's look direction (horizontal only)
                float yawRad = (float) Math.toRadians(caster.rotationYaw);
                double dirX = -Math.sin(yawRad);
                double dirZ = Math.cos(yawRad);

                double launchDist = Math.max(4.0, maxRange * 0.5);

                targetX = caster.posX + dirX * launchDist;
                targetY = caster.posY;
                targetZ = caster.posZ + dirZ * launchDist;
            }

            launchTowardTarget(caster);
        }
    }

    /**
     * Calculate the initial vertical velocity needed to reach a target height
     * in Minecraft's physics (gravity=0.08, vertical drag=0.98).
     * Uses iterative simulation since the drag makes a closed-form solution impractical.
     */
    private static double calculateLaunchVelocity(double targetHeight) {
        // Binary search for the initial velocity that reaches targetHeight
        double lo = 0.0, hi = 10.0;
        for (int iter = 0; iter < 30; iter++) {
            double mid = (lo + hi) / 2.0;
            double maxY = simulateMaxHeight(mid);
            if (maxY < targetHeight) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return (lo + hi) / 2.0;
    }

    /**
     * Simulate Minecraft vertical physics to find peak height reached
     * with a given initial upward velocity.
     */
    private static double simulateMaxHeight(double vy) {
        double y = 0;
        double maxY = 0;
        for (int t = 0; t < 200 && vy > 0; t++) {
            y += vy;
            vy -= 0.08;  // gravity
            vy *= 0.98;  // vertical drag
            if (y > maxY) maxY = y;
        }
        return maxY;
    }

    /**
     * How many ticks a body with that upward speed takes to come down to that height from here.
     */
    private int ticksUntilDown(double vy, double height) {
        double y = 0;
        int ticks = 0;
        do {
            y += vy;
            vy = (vy - 0.08) * 0.98;
            ticks++;
        } while (ticks < maxAirTicks && (vy >= 0 || y > height));
        return ticks;
    }

    /**
     * The first tick's speed that covers the distance in that many ticks, as the air takes 9% each tick.
     *
     * @param firstKept what is left of the speed after the first tick, less where that one leaves the ground
     */
    private static double speedToCover(double distance, int ticks, double firstKept) {
        return distance / (1.0 + firstKept * (1.0 - Math.pow(AIR_DRAG, ticks - 1)) / (1.0 - AIR_DRAG));
    }

    /**
     * Keeps an NPC on its way to the mark: fast enough to be there as it lands, and no further.
     */
    private void steerToMark(EntityLivingBase caster) {
        double dx = targetX - caster.posX;
        double dz = targetZ - caster.posZ;
        double distance = Math.sqrt(dx * dx + dz * dz);
        double speed = 0;
        if (distance > 0.001) {
            double now = Math.sqrt(caster.motionX * caster.motionX + caster.motionZ * caster.motionZ);
            double needed = speedToCover(distance, ticksUntilDown(caster.motionY, targetY - caster.posY), AIR_DRAG);
            speed = Math.min(distance, Math.max(now, needed)) / distance;
        }
        caster.motionX = dx * speed;
        caster.motionZ = dz * speed;
        caster.velocityChanged = true;
    }

    /**
     * Calculate ballistic arc and launch caster toward target.
     * leapHeight = exact peak height in blocks above launch point.
     * leapSpeed = velocity multiplier (faster motion, same height).
     */
    private void launchTowardTarget(EntityLivingBase caster) {
        double dx = targetX - caster.posX;
        double dy = targetY - caster.posY;
        double dz = targetZ - caster.posZ;
        double horizontalDist = Math.sqrt(dx * dx + dz * dz);

        // Calculate vertical velocity to reach exact leapHeight
        double arcHeight = Math.max(1.0, leapHeight);
        double vy = calculateLaunchVelocity(arcHeight);

        // For AOE_SELF or very close targets, just hop in place
        if (horizontalDist < 0.5) {
            caster.motionX = 0;
            caster.motionZ = 0;
            caster.motionY = vy;
            hasLaunched = true;
            if (!isPreview() && caster instanceof EntityNPCInterface) {
                ((EntityNPCInterface) caster).setNpcJumpingState(true);
            }
            if (!isPreview()) {
                if (caster instanceof EntityPlayerMP) {
                    ((EntityPlayerMP) caster).playerNetServerHandler.sendPacket(
                        new S12PacketEntityVelocity(caster));
                } else {
                    caster.velocityChanged = true;
                }
                caster.worldObj.playSoundAtEntity(caster, "mob.irongolem.throw", 0.8f, 0.8f);
            }
            return;
        }

        // Cap the distance if too far
        if (horizontalDist > maxRange) {
            double scale = maxRange / horizontalDist;
            dx *= scale;
            dz *= scale;
            horizontalDist = maxRange;
            targetX = caster.posX + dx;
            targetZ = caster.posZ + dz;
        }

        // Choose flight time based on distance, scaled by speed (faster = fewer ticks)
        double speedFactor = Math.max(0.1, leapSpeed);
        int flightTicks = (int) Math.max(10, Math.min(horizontalDist * 1.5 / speedFactor, 40));

        // Adjust vertical velocity for height difference between start and target
        if (dy > 0) {
            vy += dy / flightTicks * 1.5; // Going up - need more velocity
        } else if (dy < 0) {
            vy += dy / flightTicks * 0.3; // Going down - gravity helps
        }

        // An NPC is steered onto its mark as it flies, so its speed only sets how soon it is above it.
        // Nothing steers a player, who flies for as long as the arc takes to come down.
        double vHorizontal = isPlayerCaster(caster)
            ? speedToCover(horizontalDist, ticksUntilDown(vy, dy), caster.onGround ? GROUND_DRAG : AIR_DRAG)
            : speedToCover(horizontalDist, flightTicks, AIR_DRAG);

        // Normalize horizontal direction and apply velocity
        double dirX = dx / horizontalDist;
        double dirZ = dz / horizontalDist;

        caster.motionX = dirX * vHorizontal;
        caster.motionZ = dirZ * vHorizontal;
        caster.motionY = vy;

        hasLaunched = true;
        if (!isPreview() && caster instanceof EntityNPCInterface) {
            ((EntityNPCInterface) caster).setNpcJumpingState(true);
        }
        if (!isPreview()) {
            // Use direct S12 packet for players to ensure velocity reaches client
            // before flight code can override it
            if (caster instanceof EntityPlayerMP) {
                ((EntityPlayerMP) caster).playerNetServerHandler.sendPacket(
                    new S12PacketEntityVelocity(caster));
            } else {
                caster.velocityChanged = true;
            }
        }

        // Face the target
        float targetYaw = (float) (Math.atan2(-dx, dz) * 180.0D / Math.PI);
        caster.rotationYaw = targetYaw;
        caster.rotationYawHead = targetYaw;
    }

    @Override
    public void onActiveTick(EntityLivingBase caster, EntityLivingBase target, int tick) {
        if (!hasLaunched) return;
        if (hasLanded) return;

        boolean playerCaster = isPlayerCaster(caster);
        boolean activeMovementLocked = isMovementLockedDuringActive();
        boolean forceHorizontalControl = !playerCaster || activeMovementLocked;

        airTicks++;

        // Continuously reset fall distance during slam to prevent fall damage
        if (!isPreview()) {
            caster.fallDistance = 0;
        }

        // Track peak height for damage scaling
        if (caster.posY > peakY) {
            peakY = caster.posY;
        }

        // Air slam: accelerate descent smoothly via velocity; landing uses normal collision.
        if (airSlam && !isPreview() && !hasLanded) {
            if (forceHorizontalControl) {
                caster.motionX *= 0.2;
                caster.motionZ *= 0.2;
            }
            double nextMotionY = caster.motionY - 0.18;
            caster.motionY = Math.max(-1.6, nextMotionY);
            if (caster instanceof EntityPlayerMP) {
                // Only push authoritative velocity every tick when ACTIVE movement is locked.
                if (forceHorizontalControl) {
                    ((EntityPlayerMP) caster).playerNetServerHandler.sendPacket(
                        new S12PacketEntityVelocity(caster));
                }
            } else {
                caster.velocityChanged = true;
            }
        }

        // Prevent NPC navigator from interfering with ballistic arc.
        // lockMovement=WINDUP means applyMovementControl() doesn't clear
        // the navigator during ACTIVE, so AI pathfinding could add motion.
        if (!isPreview() && caster instanceof EntityNPCInterface) {
            ((EntityNPCInterface) caster).getNavigator().clearPathEntity();
        }

        if (!isPreview() && !playerCaster && !caster.worldObj.isRemote) {
            steerToMark(caster);
        }

        // Check if slam trajectory is blocked by a solid barrier
        if (!isPreview() && !caster.worldObj.isRemote) {
            double moveX = caster.motionX;
            double moveZ = caster.motionZ;
            double hSpeed = Math.sqrt(moveX * moveX + moveZ * moveZ);
            if (hSpeed > 0.01) {
                double normX = moveX / hSpeed;
                double normZ = moveZ / hSpeed;
                if (isMovementBlockedByBarrier(caster, normX, normZ, hSpeed)) {
                    caster.motionX = 0;
                    caster.motionZ = 0;
                    if (caster instanceof EntityPlayerMP) {
                        ((EntityPlayerMP) caster).playerNetServerHandler.sendPacket(
                            new S12PacketEntityVelocity(caster));
                    } else {
                        caster.velocityChanged = true;
                    }
                }
            }
        }

        // Track if entity has risen above launch position.
        // This prevents premature landing detection for players, where
        // server-side caster.onGround remains true from stale C03 packets
        // until the velocity S12 round-trip completes (can take 4-8+ ticks).
        if (!hasRisen && caster.posY > startY + 0.5) {
            hasRisen = true;
        }

        // Landing detection uses different grace periods for NPC vs Player.
        // NPCs: server physics is authoritative, onGround is accurate after 3 ticks.
        // Players: onGround depends on C03 packets, needs longer grace + rise confirmation.
        int graceTicks = isPlayerCaster(caster) ? PLAYER_LANDING_GRACE_TICKS : NPC_LANDING_GRACE_TICKS;
        if (airTicks > graceTicks) {
            if (hasRisen && (caster.onGround || caster.isCollidedHorizontally)) {
                onLanding(caster, caster.worldObj);
                return;
            }
            // Safety: if entity hasn't risen after triple the grace period,
            // the launch may have failed (blocked by ceiling, etc.) - force landing
            if (!hasRisen && airTicks > graceTicks * 3) {
                onLanding(caster, caster.worldObj);
                return;
            }
        }

        // Timeout protection - force landing after max air time
        if (airTicks >= maxAirTicks) {
            onLanding(caster, caster.worldObj);
            return;
        }

        // Face toward destination while in air unless player ACTIVE movement is unlocked.
        // Unlocked players keep free horizontal drift/look control.
        if (!isPreview()) {
            if (forceHorizontalControl) {
                double dx = targetX - caster.posX;
                double dz = targetZ - caster.posZ;
                if (dx * dx + dz * dz > 0.25) {
                    float targetYaw = (float) (Math.atan2(-dx, dz) * 180.0D / Math.PI);
                    caster.rotationYaw = targetYaw;
                    caster.rotationYawHead = targetYaw;
                    if (playerCaster) {
                        caster.velocityChanged = true;
                    }
                }
            }
        }
    }

    /**
     * Called when caster lands - deal AOE damage and signal completion.
     */
    private void onLanding(EntityLivingBase caster, World world) {
        hasLanded = true;
        if (!isPreview() && caster instanceof EntityNPCInterface) {
            ((EntityNPCInterface) caster).setNpcJumpingState(false);
        }
        restoreFlightIfNeeded(caster);

        // Stop horizontal momentum only when movement is controlled by the ability.
        if (!isPlayerCaster(caster) || isMovementLockedDuringActive()) {
            caster.motionX = 0;
            caster.motionZ = 0;
        }

        if (!isPreview()) {
            // Reset fall distance to prevent fall damage on landing
            caster.fallDistance = 0;
            caster.velocityChanged = true;
        }

        if (world.isRemote && !isPreview()) return;
        if (isPreview()) return;

        // Play slam impact sound on landing
        world.playSoundAtEntity(caster, "random.explode", 1.0f, 1.0f);

        // Scale damage based on height for both air and ground slams
        float effectiveDamage = damage;
        float heightMultiplier = 1.0f;
        if (airSlam) {
            // Air slam: scale based on total fall distance
            double fallDistance = airSlamStartY - caster.posY;
            if (fallDistance < 0) fallDistance = 0;
            float heightFactor = (float) Math.min(1.0, fallDistance / Math.max(1.0, leapHeight));
            heightMultiplier = Math.max(0.25f, heightFactor);
            effectiveDamage = damage * heightMultiplier;
        } else {
            // Ground slam: scale based on arc height reached
            double arcHeight = peakY - startY;
            if (arcHeight > 0) {
                float heightFactor = (float) Math.min(1.0, arcHeight / Math.max(1.0, leapHeight));
                heightMultiplier = Math.max(0.25f, heightFactor);
                effectiveDamage = damage * heightMultiplier;
            }
        }

        // Set multiplier so extenders (e.g. DBC Addon) can apply height scaling to their own damage calc
        setDamageMultiplier(heightMultiplier);

        // Find all entities in radius
        @SuppressWarnings("unchecked")
        List<Entity> entities = world.getEntitiesWithinAABBExcludingEntity(
            caster, caster.boundingBox.expand(radius, radius / 2, radius));

        for (Entity entity : entities) {
            if (entity instanceof EntityLivingBase && entity != caster) {
                EntityLivingBase livingTarget = (EntityLivingBase) entity;
                if (!AbilityTargetHelper.shouldAffect(caster, livingTarget, TargetFilter.ENEMIES, false)) continue;

                // Check if actually within radius (bounding box is a cube, we want a circle)
                double dx = livingTarget.posX - caster.posX;
                double dz = livingTarget.posZ - caster.posZ;
                if (dx * dx + dz * dz <= radius * radius) {
                    // Apply damage with scripted event support
                    boolean wasHit = applyAbilityDamage(caster, livingTarget, effectiveDamage, knockbackStrength);
                    if (wasHit) {
                        applyEffects(livingTarget);
                    }
                }
            }
        }

        setDamageMultiplier(1.0f); // Reset after damage loop

        // Spawn particles
        spawnSlamParticles(world, caster.posX, caster.posY, caster.posZ);

        // Signal completion AFTER damage — signalCompletion triggers onComplete which resets state
        signalCompletion();
    }

    /**
     * Spawn visual particles for the slam effect.
     */
    private void spawnSlamParticles(World world, double x, double y, double z) {
        // Spawn explosion particles in a ring
        for (int i = 0; i < 20; i++) {
            double angle = (i / 20.0) * Math.PI * 2;
            double px = x + Math.cos(angle) * radius * 0.8;
            double pz = z + Math.sin(angle) * radius * 0.8;
            world.spawnParticle("explode", px, y + 0.5, pz, 0, 0.1, 0);
        }

        // Spawn smoke at center
        for (int i = 0; i < 10; i++) {
            world.spawnParticle("smoke", x, y + 0.2, z,
                (world.rand.nextDouble() - 0.5) * 0.3,
                world.rand.nextDouble() * 0.2,
                (world.rand.nextDouble() - 0.5) * 0.3);
        }

        // Ground crack particles - check if block is valid
        net.minecraft.block.Block groundBlock = world.getBlock((int) x, (int) y - 1, (int) z);
        if (groundBlock != null && groundBlock.getMaterial().isSolid()) {
            int blockId = net.minecraft.block.Block.getIdFromBlock(groundBlock);
            if (blockId > 0) {
                for (int i = 0; i < 15; i++) {
                    double angle = world.rand.nextDouble() * Math.PI * 2;
                    double dist = world.rand.nextDouble() * radius * 0.6;
                    double px = x + Math.cos(angle) * dist;
                    double pz = z + Math.sin(angle) * dist;
                    world.spawnParticle("blockcrack_" + blockId + "_0", px, y + 0.1, pz, 0, 0.2, 0);
                }
            }
        }
    }

    @Override
    public void onComplete(EntityLivingBase caster, EntityLivingBase target) {
        if (!isPreview() && caster instanceof EntityNPCInterface) {
            ((EntityNPCInterface) caster).setNpcJumpingState(false);
        }
        restoreFlightIfNeeded(caster);
        hasLaunched = false;
        hasLanded = false;
        hasRisen = false;
        airTicks = 0;
        airSlam = false;
        airSlamStartY = 0;
        peakY = 0;
        wasFlying = false;
    }

    @Override
    public void onInterrupt(EntityLivingBase caster, DamageSource source, float damage) {
        if (!isPreview() && caster instanceof EntityNPCInterface) {
            ((EntityNPCInterface) caster).setNpcJumpingState(false);
        }
        restoreFlightIfNeeded(caster);
        hasLaunched = false;
        hasLanded = false;
        hasRisen = false;
        airTicks = 0;
        airSlam = false;
        airSlamStartY = 0;
        peakY = 0;
        wasFlying = false;
    }

    @Override
    public void cleanup() {
        // Caster may be unavailable here; flight restoration is handled in onComplete/onInterrupt.
        hasLaunched = false;
        hasLanded = false;
        hasRisen = false;
        airTicks = 0;
        airSlam = false;
        airSlamStartY = 0;
        peakY = 0;
        wasFlying = false;
    }

    @Override
    public void reset() {
        super.reset();
        hasLaunched = false;
        hasLanded = false;
        hasRisen = false;
        airTicks = 0;
        airSlam = false;
        airSlamStartY = 0;
        peakY = 0;
        wasFlying = false;
    }

    /**
     * Restore player flight if it was disabled for an air slam.
     */
    private void restoreFlightIfNeeded(EntityLivingBase caster) {
        if (airSlam && wasFlying && caster instanceof EntityPlayerMP) {
            EntityPlayerMP mp = (EntityPlayerMP) caster;
            if (!mp.capabilities.isFlying) {
                mp.capabilities.isFlying = true;
                mp.sendPlayerAbilities();
            }
        }
    }

    @Override
    public int getMaxPreviewDuration() {
        return 60;
    }

    @Override
    public TelegraphInstance createTelegraph(EntityLivingBase caster, EntityLivingBase target) {
        // Check if telegraph should be shown
        if (!isShowTelegraph() || getTelegraphType() == TelegraphType.NONE) {
            return null;
        }

        // Telegraph shows at landing zone
        if (targetingMode == TargetingMode.AOE_SELF) {
            // AOE_SELF: telegraph at caster position, and it follows a caster that is pushed
            targetX = caster.posX;
            targetY = caster.posY;
            targetZ = caster.posZ;
        } else if (targetingMode == TargetingMode.AOE_TARGET && target != null) {
            // AOE_TARGET: telegraph at target position, follows target during windup
            targetX = target.posX;
            targetY = target.posY;
            targetZ = target.posZ;
        } else {
            // Fallback to caster position
            targetX = caster.posX;
            targetY = caster.posY;
            targetZ = caster.posZ;
        }

        // Create telegraph at the appropriate position — always project to actual ground for landing zone
        double groundY = findGroundLevel(caster.worldObj, targetX, targetY, targetZ, 64);

        Telegraph telegraph = Telegraph.circle(radius);
        int windUp = getWindUpTicks();
        telegraph.setDurationTicks(windUp);
        telegraph.setColor(windUpColor);
        telegraph.setWarningColor(activeColor);
        telegraph.setWarningStartTick(Math.max(5, windUp / 4));
        telegraph.setHeightOffset(telegraphHeightOffset);
        telegraph.setGroundSearchRange(64); // Slam always projects to actual ground (landing zone)

        TelegraphInstance instance = new TelegraphInstance(telegraph, targetX, groundY, targetZ, caster.rotationYaw);
        instance.setCasterEntityId(caster.getEntityId());

        // NPC AOE_TARGET: telegraph follows target during windup, as far as the leap goes
        // Player: telegraph lies where the look will take the leap
        if (!isPlayerCaster(caster) && targetingMode == TargetingMode.AOE_TARGET && target != null) {
            instance.setEntityIdToFollow(target.getEntityId());
            instance.setWithin(maxRange);
        } else {
            instance.setEntityIdToFollow(caster.getEntityId());
            if (isPlayerCaster(caster) && targetingMode != TargetingMode.AOE_SELF) {
                instance.setTrackFollowedEntityYaw(true);
                instance.setAhead((float) Math.max(4.0, maxRange * 0.5));
            }
        }

        return instance;
    }

    @Override
    public float getTelegraphRadius() {
        return radius;
    }

    @Override
    public void writeTypeNBT(NBTTagCompound nbt) {
        nbt.setFloat("damage", damage);
        nbt.setFloat("radius", radius);
        nbt.setFloat("knockback", knockbackStrength);
        nbt.setFloat("leapSpeed", leapSpeed);
        nbt.setFloat("leapHeight", leapHeight);
    }

    @Override
    public void readTypeNBT(NBTTagCompound nbt) {
        damage = nbt.getFloat("damage");
        radius = nbt.getFloat("radius");
        knockbackStrength = nbt.getFloat("knockback");
        leapSpeed = nbt.getFloat("leapSpeed");
        leapHeight = nbt.getFloat("leapHeight");
    }

    // Getters & Setters
    public float getDamage() {
        return damage;
    }

    public void setDamage(float damage) {
        this.damage = damage;
    }

    @Override
    public float getDisplayDamage() { return damage; }

    public float getRadius() {
        return radius;
    }

    public void setRadius(float radius) {
        this.radius = radius;
    }

    public float getKnockbackStrength() {
        return knockbackStrength;
    }

    public void setKnockbackStrength(float knockbackStrength) {
        this.knockbackStrength = knockbackStrength;
    }

    public float getLeapSpeed() {
        return leapSpeed;
    }

    public void setLeapSpeed(float leapSpeed) {
        this.leapSpeed = leapSpeed;
    }

    public float getLeapHeight() {
        return leapHeight;
    }

    public void setLeapHeight(float leapHeight) {
        this.leapHeight = leapHeight;
    }

    @SideOnly(Side.CLIENT)
    @Override
    public void getAbilityDefinitions(List<FieldDef> defs) {
        defs.addAll(Arrays.asList(
            FieldDef.floatField("enchantment.damage", this::getDamage, this::setDamage),
            FieldDef.row(
                FieldDef.floatField("gui.radius", this::getRadius, this::setRadius),
                FieldDef.floatField("ability.knockback", this::getKnockbackStrength, this::setKnockbackStrength)
            ),
            FieldDef.section("ability.section.leap"),
            FieldDef.row(
                FieldDef.floatField("gui.speed", this::getLeapSpeed, this::setLeapSpeed),
                FieldDef.floatField("gui.height", this::getLeapHeight, this::setLeapHeight)
            ),
            AbilityFieldDefs.effectsListField("ability.effects", this::getEffects, this::setEffects)
        ));
    }
}
