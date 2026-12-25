package kamkeel.npcs.controllers.data.ability.type.energy;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import kamkeel.npcs.controllers.data.ability.AbilityVariant;
import kamkeel.npcs.controllers.data.ability.enums.LockMode;
import kamkeel.npcs.controllers.data.ability.enums.TargetingMode;
import kamkeel.npcs.controllers.data.ability.data.energy.EnergyBarrierData;
import kamkeel.npcs.controllers.data.ability.data.energy.EnergyDisplayData;
import kamkeel.npcs.controllers.data.ability.data.energy.EnergyPanelData;
import kamkeel.npcs.controllers.data.telegraph.Telegraph;
import kamkeel.npcs.controllers.data.telegraph.TelegraphInstance;
import kamkeel.npcs.controllers.data.telegraph.TelegraphType;
import kamkeel.npcs.entity.EntityEnergyBarrier;
import kamkeel.npcs.entity.EntityEnergyPanel;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.nbt.NBTTagCompound;
import noppes.npcs.client.gui.builder.FieldDef;

import java.util.Arrays;
import java.util.List;

/**
 * Energy Wall ability: Spawns a placeable flat energy barrier.
 * Can float above ground (configurable height offset).
 * Optional launching mode fires the wall forward with damage/knockback.
 */
public class AbilityWall extends AbilityBarrier {

    /** How deep the mark under a wall is, in blocks. */
    private static final float WALL_MARK_DEPTH = 1.0f;

    private final EnergyPanelData panelData;

    public AbilityWall() {
        super(
            new EnergyDisplayData(0x44FFCC, 0x22CCAA, true, 0.3f, 0.4f, 0.5f, 0.0f),
            new EnergyBarrierData(80.0f, true, 160, true)
        );
        this.panelData = new EnergyPanelData(4.0f, 3.0f, 0.0f);
        this.typeId = "ability.cnpc.wall";
        this.name = "Wall";
        this.targetingMode = TargetingMode.AGGRO_TARGET;
        this.maxRange = 15.0f;
        this.minRange = 2.0f;
        this.cooldownTicks = 80;
        this.windUpTicks = 20;
        this.lockMovement = LockMode.WINDUP;
        this.telegraphType = TelegraphType.LINE;
        this.showTelegraph = true;
        this.windUpAnimationName = "";
        this.activeAnimationName = "";

        this.defaultIconLayers = new DefaultIconLayer[]{
            new DefaultIconLayer("customnpcs:textures/gui/ability/wall.png"),
            new DefaultIconLayer("customnpcs:textures/gui/ability/wall_overlay.png",
                () -> isOuterColorEnabled() ? getOuterColor() : getInnerColor())
        };
    }

    @Override
    public boolean hasDamage() {
        return panelData.launching; // Only has damage when launching
    }

    // ==================== ABSTRACT IMPLEMENTATIONS ====================

    /**
     * A line across the way, under the wall, which stands there from the first tick of the windup.
     */
    @Override
    public TelegraphInstance createTelegraph(EntityLivingBase caster, EntityLivingBase target) {
        TelegraphInstance shown = super.createTelegraph(caster, target);
        if (shown == null) return null;

        Telegraph look = shown.getTelegraph();
        look.setLength(WALL_MARK_DEPTH);
        look.setWidth(panelData.panelWidth);
        double[] place = placeOf(caster, target);
        double yawRad = Math.toRadians(place[2]);
        double x = place[0] + Math.sin(yawRad) * WALL_MARK_DEPTH * 0.5;
        double z = place[1] - Math.cos(yawRad) * WALL_MARK_DEPTH * 0.5;
        TelegraphInstance instance = new TelegraphInstance(look, x,
            findGroundLevel(caster.worldObj, x, caster.posY, z), z, (float) place[2]);
        instance.setCasterEntityId(caster.getEntityId());
        return instance;
    }

    /**
     * Where the wall stands and faces: x, z and yaw.
     */
    private double[] placeOf(EntityLivingBase caster, EntityLivingBase target) {
        double placeX, placeZ;
        float yaw;

        if (target != null) {
            double dx = target.posX - caster.posX;
            double dz = target.posZ - caster.posZ;
            double dist = Math.sqrt(dx * dx + dz * dz);

            if (dist < 0.01) {
                // Target at same position — fall through to look-direction placement
                float yawRad = (float) Math.toRadians(caster.rotationYaw);
                placeX = caster.posX + (-Math.sin(yawRad) * 3.0);
                placeZ = caster.posZ + (Math.cos(yawRad) * 3.0);
                yaw = caster.rotationYaw;
            } else {
                double placeDist = Math.min(dist * 0.5, 5.0);
                placeX = caster.posX + (dx / dist) * placeDist;
                placeZ = caster.posZ + (dz / dist) * placeDist;
                yaw = (float) (Math.atan2(-dx, dz) * 180.0 / Math.PI);
            }
        } else {
            float yawRad = (float) Math.toRadians(caster.rotationYaw);
            placeX = caster.posX + (-Math.sin(yawRad) * 3.0);
            placeZ = caster.posZ + (Math.cos(yawRad) * 3.0);
            yaw = caster.rotationYaw;
        }
        return new double[]{placeX + offsetX, placeZ + offsetZ, yaw};
    }

    @Override
    protected EntityEnergyBarrier createBarrierEntity(EntityLivingBase caster, EntityLivingBase target) {
        // Place wall between caster and target
        double[] place = placeOf(caster, target);
        // The panel is centred on its position, so lift it to stand on the ground
        double placeY = caster.posY + offsetY + panelData.panelHeight * 0.5f;

        EntityEnergyPanel.PanelMode mode = panelData.launching
            ? EntityEnergyPanel.PanelMode.LAUNCHED
            : EntityEnergyPanel.PanelMode.PLACED;

        EnergyPanelData data = panelData.copy();
        data.heightOffset = 0.0f; // Y offset now handled by base class via placeY

        EntityEnergyPanel panel = new EntityEnergyPanel(
            caster.worldObj, caster,
            place[0], placeY, place[1], (float) place[2], mode,
            displayData.copy(), lightningData.copy(), barrierData.copy(), data
        );
        panel.setSourceAbility(this);
        return panel;
    }

    @Override
    public float getTelegraphRadius() {
        return Math.max(panelData.panelWidth, panelData.panelHeight) * 0.5f;
    }

    // ==================== VARIANTS ====================

    @Override
    public List<AbilityVariant> getVariants() {
        return Arrays.asList(
            new AbilityVariant("ability.variant.static", a -> {
                a.setName("Static Wall");
            }),
            new AbilityVariant("ability.variant.launched", a -> {
                AbilityWall wall = (AbilityWall) a;
                a.setName("Launched Wall");
                wall.panelData.launching = true;
                wall.panelData.launchSpeed = 0.6f;
                wall.panelData.launchDamage = 10.0f;
                wall.panelData.launchKnockback = 3.0f;
            })
        );
    }

    // ==================== TYPE-SPECIFIC NBT ====================

    @Override
    protected void writeBarrierTypeNBT(NBTTagCompound nbt) {
        panelData.writeNBT(nbt);
    }

    @Override
    protected void readBarrierTypeNBT(NBTTagCompound nbt) {
        panelData.readNBT(nbt);
        // Migrate legacy heightOffset → base class offsetY
        if (!nbt.hasKey("barrierOffsetY") && panelData.heightOffset != 0.0f) {
            offsetY = panelData.heightOffset;
            panelData.heightOffset = 0.0f;
        }
    }

    // ==================== GETTERS & SETTERS ====================

    public EnergyPanelData getPanelData() {
        return panelData;
    }

    public float getPanelWidth() {
        return panelData.panelWidth;
    }

    public void setPanelWidth(float width) {
        panelData.setPanelWidth(width);
    }

    public float getPanelHeight() {
        return panelData.panelHeight;
    }

    public void setPanelHeight(float height) {
        panelData.setPanelHeight(height);
    }

    public boolean isLaunching() {
        return panelData.launching;
    }

    public void setLaunching(boolean launching) {
        panelData.launching = launching;
    }

    public float getLaunchSpeed() {
        return panelData.launchSpeed;
    }

    public void setLaunchSpeed(float speed) {
        panelData.setLaunchSpeed(speed);
    }

    public float getLaunchDamage() {
        return panelData.launchDamage;
    }

    public void setLaunchDamage(float damage) {
        panelData.setLaunchDamage(damage);
    }

    @Override
    public float getDisplayDamage() { return panelData.launching ? panelData.launchDamage : 0; }

    public float getLaunchKnockback() {
        return panelData.launchKnockback;
    }

    public void setLaunchKnockback(float kb) {
        panelData.setLaunchKnockback(kb);
    }

    // ==================== TYPE-SPECIFIC GUI ====================

    @SideOnly(Side.CLIENT)
    @Override
    protected void addBarrierTypeDefinitions(List<FieldDef> defs) {
        defs.add(FieldDef.section("ability.section.panel"));
        defs.add(FieldDef.row(
            FieldDef.floatField("gui.width", this::getPanelWidth, this::setPanelWidth).range(0.5f, 100.0f),
            FieldDef.floatField("gui.height", this::getPanelHeight, this::setPanelHeight).range(0.5f, 100.0f)
        ));
        defs.add(FieldDef.section("ability.section.launch"));
        defs.add(FieldDef.boolField("gui.enabled", this::isLaunching, this::setLaunching)
            .hover("ability.hover.launching"));
        defs.add(FieldDef.row(
            FieldDef.floatField("stats.speed", this::getLaunchSpeed, this::setLaunchSpeed)
                .visibleWhen(this::isLaunching),
            FieldDef.floatField("enchantment.damage", this::getLaunchDamage, this::setLaunchDamage)
                .visibleWhen(this::isLaunching)
        ));
        defs.add(FieldDef.floatField("ability.knockback", this::getLaunchKnockback, this::setLaunchKnockback)
            .visibleWhen(this::isLaunching));
    }
}
