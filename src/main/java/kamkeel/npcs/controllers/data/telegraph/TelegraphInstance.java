package kamkeel.npcs.controllers.data.telegraph;

import kamkeel.npcs.controllers.data.ability.Ability;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import java.util.UUID;

/**
 * Runtime instance of an active telegraph.
 * Tracks position, timing, and state for rendering.
 */
public class TelegraphInstance {

    /** How far above the ground a leaping player drops instead of leaping, in blocks. */
    public static final double DROPS_FROM = 3.0;

    // Identity
    private String instanceId;
    private Telegraph telegraph;

    // Position (current)
    private double x;
    private double y;
    private double z;
    private float yaw;

    // Position (previous tick - for interpolation)
    private double prevX;
    private double prevY;
    private double prevZ;
    private float prevYaw;

    // Entity tracking
    private int entityIdToFollow = -1;
    private int casterEntityId = -1;
    private int targetEntityId = -1;  // For LINE telegraphs: entity to face (yaw tracking)
    private boolean trackFollowedEntityYaw = false; // Track followed entity's rotationYaw when no targetEntity

    // A leap's mark: ahead of the entity it follows, and never further from the caster than its range
    private float ahead = 0.0f;
    private float within = 0.0f;
    private boolean followedAloft = false;

    // Path: a line that ends where a block stops what it warns of
    private PathStop pathStop = PathStop.NOTHING;
    private float stride = 0.5f; // Blocks a body goes each tick: what it cannot step onto in one stops it
    private float reachBeyond = 0.0f; // Length kept past the block, for a body that hits ahead of itself
    private float length = -1.0f;
    private float prevLength = -1.0f;

    // Timing
    private int remainingTicks;
    private int totalTicks;

    // State
    private boolean isWarning = false;
    private boolean casterSeen = false;

    // Server-side tracking (for removal)
    private transient World world;
    private transient int dimensionId;

    /**
     * What ends a LINE telegraph before its full length.
     */
    public enum PathStop {
        /** Nothing: the whole line is shown. */
        NOTHING,
        /** The first block along the look of the entity it follows. */
        LOOK,
        /** The first block the entity it follows cannot step onto. */
        BODY
    }

    public TelegraphInstance() {
        this.instanceId = UUID.randomUUID().toString().substring(0, 8);
    }

    public TelegraphInstance(Telegraph telegraph, double x, double y, double z, float yaw) {
        this();
        this.telegraph = new Telegraph(telegraph);
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        // Initialize prev positions to current for first frame
        this.prevX = x;
        this.prevY = y;
        this.prevZ = z;
        this.prevYaw = yaw;
        this.remainingTicks = telegraph.getDurationTicks();
        this.totalTicks = telegraph.getDurationTicks();
    }

    // ═══════════════════════════════════════════════════════════════════
    // TICK LOGIC
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Called every tick to update telegraph state.
     *
     * @param world The world (for entity lookup)
     * @return false if telegraph should be removed
     */
    public boolean tick(World world) {
        if (remainingTicks <= 0) {
            return false;
        }

        // Save previous position for interpolation
        this.prevX = this.x;
        this.prevY = this.y;
        this.prevZ = this.z;
        this.prevYaw = this.yaw;

        remainingTicks--;

        // Gone with its caster: a player who sees the caster again is shown it anew
        if (casterEntityId >= 0 && world != null) {
            boolean loaded = world.getEntityByID(casterEntityId) != null;
            if (casterSeen && !loaded) {
                return false;
            }
            casterSeen = loaded;
        }

        // Update position if following an entity
        if (entityIdToFollow >= 0 && world != null) {
            Entity entity = world.getEntityByID(entityIdToFollow);
            if (entity != null) {
                int searchRange = (telegraph != null) ? telegraph.getGroundSearchRange() : 3;

                // Track followed entity's yaw for directional telegraphs (player casters)
                if (trackFollowedEntityYaw && targetEntityId < 0) {
                    this.yaw = entity.rotationYaw;
                }
                if (ahead > 0) {
                    followedAloft = entity.posY - entity.yOffset - Ability.findGroundLevel(world, entity.posX, entity.posY,
                        entity.posZ, searchRange) >= DROPS_FROM;
                }
                Entity caster = world.getEntityByID(casterEntityId);
                double[] mark = markFrom(entity.posX, entity.posZ, yaw,
                    caster == null ? entity.posX : caster.posX, caster == null ? entity.posZ : caster.posZ);
                this.x = mark[0];
                this.z = mark[1];
                // Find ground level below the mark for proper telegraph placement
                this.y = Ability.findGroundLevel(world, x, entity.posY, z, searchRange);
            }
        }

        // Update yaw to face target entity (for LINE telegraphs)
        if (targetEntityId >= 0 && world != null) {
            Entity target = world.getEntityByID(targetEntityId);
            if (target != null) {
                double dx = target.posX - this.x;
                double dz = target.posZ - this.z;
                this.yaw = (float) (Math.atan2(-dx, dz) * 180.0 / Math.PI);
            }
        }

        prevLength = length;
        length = openLength(world);
        if (prevLength < 0) {
            prevLength = length;
        }

        // Check for warning phase transition
        if (!isWarning && telegraph != null) {
            if (remainingTicks <= telegraph.getWarningStartTick()) {
                isWarning = true;
            }
        }

        return true;
    }

    /**
     * Where the mark lies for a followed entity and a caster at these places.
     *
     * @return x and z
     */
    public double[] markFrom(double followedX, double followedZ, float facing, double casterX, double casterZ) {
        double yawRad = Math.toRadians(facing);
        double lead = followedAloft ? 0 : ahead;
        double markX = followedX - Math.sin(yawRad) * lead;
        double markZ = followedZ + Math.cos(yawRad) * lead;
        double dx = markX - casterX;
        double dz = markZ - casterZ;
        double distance = Math.sqrt(dx * dx + dz * dz);
        if (within > 0 && distance > within) {
            markX = casterX + dx / distance * within;
            markZ = casterZ + dz / distance * within;
        }
        return new double[]{markX, markZ};
    }

    /**
     * How long the line is from here, facing this way, before a block ends it.
     */
    private float openLength(World world) {
        if (telegraph == null) return 0.0f;
        float full = telegraph.getLength();
        if (pathStop == PathStop.NOTHING || world == null) return full;
        Entity caster = world.getEntityByID(entityIdToFollow);
        if (!(caster instanceof EntityLivingBase)) return length < 0 ? full : length;

        double yawRad = Math.toRadians(yaw);
        double dirX = -Math.sin(yawRad);
        double dirZ = Math.cos(yawRad);
        if (pathStop == PathStop.BODY) {
            return (float) Ability.openDistance((EntityLivingBase) caster, dirX, dirZ, full - reachBeyond, stride)
                + reachBeyond;
        }

        double pitchRad = Math.toRadians(caster.rotationPitch);
        double flat = Math.cos(pitchRad) * full;
        double eyeY = caster.posY - caster.yOffset + caster.getEyeHeight() - 0.15;
        MovingObjectPosition hit = world.func_147447_a(Vec3.createVectorHelper(x, eyeY, z),
            Vec3.createVectorHelper(x + dirX * flat, eyeY - Math.sin(pitchRad) * full, z + dirZ * flat),
            false, true, false);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) return (float) flat;
        double dx = hit.hitVec.xCoord - x;
        double dz = hit.hitVec.zCoord - z;
        return (float) Math.sqrt(dx * dx + dz * dz) + reachBeyond;
    }

    /**
     * Get progress from 0.0 (just started) to 1.0 (finished).
     */
    public float getProgress() {
        if (totalTicks <= 0) return 1.0f;
        return 1.0f - ((float) remainingTicks / (float) totalTicks);
    }

    /**
     * Get the current display color (normal or warning).
     */
    public int getCurrentColor() {
        if (telegraph == null) return 0x80FF0000;
        return isWarning ? telegraph.getWarningColor() : telegraph.getColor();
    }

    /**
     * Get alpha-modulated color for breathing animation.
     */
    public int getAnimatedColor(float partialTicks) {
        int baseColor = getCurrentColor();
        if (telegraph == null || !telegraph.isAnimated()) {
            return baseColor;
        }

        // Breathing animation: slow, smooth modulation of alpha
        float time = (totalTicks - remainingTicks) + partialTicks;
        // Slower breathing: 0.08 for ~4 second cycle, smoother sine curve
        float breathPhase = (float) Math.sin(time * 0.08);
        // Smooth easing: square the sine for more organic feel, range 0.5 to 1.0
        float pulse = 0.5f + (breathPhase * breathPhase * 0.5f * Math.signum(breathPhase));

        int alpha = (baseColor >> 24) & 0xFF;
        int r = (baseColor >> 16) & 0xFF;
        int g = (baseColor >> 8) & 0xFF;
        int b = baseColor & 0xFF;

        alpha = (int) (alpha * pulse);

        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    // ═══════════════════════════════════════════════════════════════════
    // INTERPOLATED POSITION (for smooth rendering)
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Get interpolated X position for smooth rendering.
     */
    public double getInterpolatedX(float partialTicks) {
        return prevX + (x - prevX) * partialTicks;
    }

    /**
     * Get interpolated Y position for smooth rendering.
     */
    public double getInterpolatedY(float partialTicks) {
        return prevY + (y - prevY) * partialTicks;
    }

    /**
     * Get interpolated Z position for smooth rendering.
     */
    public double getInterpolatedZ(float partialTicks) {
        return prevZ + (z - prevZ) * partialTicks;
    }

    /**
     * Get the length a LINE telegraph is drawn with.
     */
    public float getInterpolatedLength(float partialTicks) {
        if (pathStop == PathStop.NOTHING) return telegraph == null ? 0.0f : telegraph.getLength();
        return length < 0 ? 0.0f : prevLength + (length - prevLength) * partialTicks;
    }

    /**
     * Get interpolated yaw for smooth rendering.
     * Handles angle wrapping for smooth rotation.
     */
    public float getInterpolatedYaw(float partialTicks) {
        // Handle angle wrapping to prevent spinning the wrong way
        float diff = yaw - prevYaw;
        while (diff > 180.0f) diff -= 360.0f;
        while (diff < -180.0f) diff += 360.0f;
        return prevYaw + diff * partialTicks;
    }

    // ═══════════════════════════════════════════════════════════════════
    // NBT SERIALIZATION
    // ═══════════════════════════════════════════════════════════════════

    public NBTTagCompound writeNBT() {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("instanceId", instanceId);

        if (telegraph != null) {
            nbt.setTag("telegraph", telegraph.writeNBT());
        }

        nbt.setDouble("x", x);
        nbt.setDouble("y", y);
        nbt.setDouble("z", z);
        nbt.setFloat("yaw", yaw);

        nbt.setInteger("entityIdToFollow", entityIdToFollow);
        nbt.setInteger("casterEntityId", casterEntityId);
        nbt.setInteger("targetEntityId", targetEntityId);
        nbt.setBoolean("trackFollowedYaw", trackFollowedEntityYaw);
        nbt.setFloat("ahead", ahead);
        nbt.setFloat("within", within);
        nbt.setInteger("pathStop", pathStop.ordinal());
        nbt.setFloat("reachBeyond", reachBeyond);
        nbt.setFloat("stride", stride);

        nbt.setInteger("remainingTicks", remainingTicks);
        nbt.setInteger("totalTicks", totalTicks);

        nbt.setBoolean("isWarning", isWarning);

        return nbt;
    }

    public void readNBT(NBTTagCompound nbt) {
        this.instanceId = nbt.getString("instanceId");

        if (nbt.hasKey("telegraph")) {
            this.telegraph = new Telegraph();
            this.telegraph.readNBT(nbt.getCompoundTag("telegraph"));
        }

        this.x = nbt.getDouble("x");
        this.y = nbt.getDouble("y");
        this.z = nbt.getDouble("z");
        this.yaw = nbt.getFloat("yaw");

        this.entityIdToFollow = nbt.getInteger("entityIdToFollow");
        this.casterEntityId = nbt.getInteger("casterEntityId");
        this.targetEntityId = nbt.getInteger("targetEntityId");
        this.trackFollowedEntityYaw = nbt.hasKey("trackFollowedYaw") && nbt.getBoolean("trackFollowedYaw");
        this.ahead = nbt.getFloat("ahead");
        this.within = nbt.getFloat("within");
        this.pathStop = PathStop.values()[nbt.getInteger("pathStop")];
        this.reachBeyond = nbt.getFloat("reachBeyond");
        if (nbt.hasKey("stride")) this.stride = nbt.getFloat("stride");

        this.remainingTicks = nbt.getInteger("remainingTicks");
        this.totalTicks = nbt.getInteger("totalTicks");

        this.isWarning = nbt.getBoolean("isWarning");
    }

    // ═══════════════════════════════════════════════════════════════════
    // GETTERS & SETTERS
    // ═══════════════════════════════════════════════════════════════════

    public String getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }

    public Telegraph getTelegraph() {
        return telegraph;
    }

    public void setTelegraph(Telegraph telegraph) {
        this.telegraph = telegraph;
    }

    public double getX() {
        return x;
    }

    public void setX(double x) {
        this.x = x;
    }

    public double getY() {
        return y;
    }

    public void setY(double y) {
        this.y = y;
    }

    public double getZ() {
        return z;
    }

    public void setZ(double z) {
        this.z = z;
    }

    public float getYaw() {
        return yaw;
    }

    public void setYaw(float yaw) {
        this.yaw = yaw;
    }

    public int getEntityIdToFollow() {
        return entityIdToFollow;
    }

    public void setEntityIdToFollow(int entityIdToFollow) {
        this.entityIdToFollow = entityIdToFollow;
    }

    /**
     * Locks the telegraph at its current position and direction.
     * Stops following any entity - used when ability commits to action.
     */
    public void lockPosition() {
        this.entityIdToFollow = -1;
        this.targetEntityId = -1;
    }

    public int getCasterEntityId() {
        return casterEntityId;
    }

    public void setCasterEntityId(int casterEntityId) {
        this.casterEntityId = casterEntityId;
    }

    public int getTargetEntityId() {
        return targetEntityId;
    }

    public void setTargetEntityId(int targetEntityId) {
        this.targetEntityId = targetEntityId;
    }

    public boolean isTrackFollowedEntityYaw() {
        return trackFollowedEntityYaw;
    }

    public void setTrackFollowedEntityYaw(boolean track) {
        this.trackFollowedEntityYaw = track;
    }

    /**
     * Lie this far in front of the followed entity, the way it faces. One three blocks up or more
     * drops straight down instead, as a player's air slam does.
     */
    public void setAhead(float ahead) {
        this.ahead = ahead;
    }

    /**
     * Never lie further than this from the caster; 0 for no limit.
     */
    public void setWithin(float within) {
        this.within = within;
    }

    public PathStop getPathStop() {
        return pathStop;
    }

    /**
     * End the line where a block stops what it warns of.
     *
     * @param beyond length kept past that block
     */
    public void setPathStop(PathStop pathStop, float beyond) {
        this.pathStop = pathStop;
        this.reachBeyond = beyond;
    }

    /**
     * How far the body goes each tick, where the line is a body's way.
     */
    public void setStride(float stride) {
        this.stride = stride;
    }

    public int getRemainingTicks() {
        return remainingTicks;
    }

    public void setRemainingTicks(int remainingTicks) {
        this.remainingTicks = remainingTicks;
    }

    public int getTotalTicks() {
        return totalTicks;
    }

    public void setTotalTicks(int totalTicks) {
        this.totalTicks = totalTicks;
    }

    public boolean isWarning() {
        return isWarning;
    }

    public void setWarning(boolean warning) {
        isWarning = warning;
    }

    public World getWorld() {
        return world;
    }

    public void setWorld(World world) {
        this.world = world;
        if (world != null) {
            this.dimensionId = world.provider.dimensionId;
        }
    }

    public int getDimensionId() {
        return dimensionId;
    }

    public void setDimensionId(int dimensionId) {
        this.dimensionId = dimensionId;
    }
}
