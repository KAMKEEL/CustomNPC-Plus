package noppes.npcs.client.model.part;

import net.minecraft.client.model.ModelRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.util.MathHelper;
import noppes.npcs.client.ClientProxy;
import noppes.npcs.client.model.ModelMPM;
import noppes.npcs.client.model.part.legs.ModelDigitigradeLegs;
import noppes.npcs.client.model.part.legs.ModelMermaidLegs;
import noppes.npcs.client.model.part.legs.ModelMermaidLegs2;
import noppes.npcs.client.model.part.legs.ModelNagaLegs;
import noppes.npcs.client.model.util.ModelScaleRenderer;
import noppes.npcs.constants.EnumAnimation;
import noppes.npcs.constants.EnumAnimationPart;
import noppes.npcs.controllers.data.FramePart;
import noppes.npcs.entity.EntityCustomNpc;
import noppes.npcs.entity.data.ModelPartData;
import org.lwjgl.opengl.GL11;

public class ModelLegs extends ModelScaleRenderer {
    private EntityCustomNpc entity;
    public ModelScaleRenderer leg1, leg2;
    private ModelRenderer spider;
    private ModelRenderer horse;
    private ModelNagaLegs naga;
    private ModelDigitigradeLegs digitigrade;
    private ModelMermaidLegs mermaid;
    private ModelMermaidLegs2 mermaid2;

    private ModelRenderer spiderLeg1;
    private ModelRenderer spiderLeg2;
    private ModelRenderer spiderLeg3;
    private ModelRenderer spiderLeg4;
    private ModelRenderer spiderLeg5;
    private ModelRenderer spiderLeg6;
    private ModelRenderer spiderLeg7;
    private ModelRenderer spiderLeg8;
    private ModelRenderer spiderBody;
    private ModelRenderer spiderNeck;

    private ModelRenderer backLeftLeg;
    private ModelRenderer backLeftShin;
    private ModelRenderer backLeftHoof;

    private ModelRenderer backRightLeg;
    private ModelRenderer backRightShin;
    private ModelRenderer backRightHoof;

    private ModelRenderer frontLeftLeg;
    private ModelRenderer frontLeftShin;
    private ModelRenderer frontLeftHoof;

    private ModelRenderer frontRightLeg;
    private ModelRenderer frontRightShin;
    private ModelRenderer frontRightHoof;

    private ModelMPM base;

    public ModelLegs(ModelMPM base, ModelScaleRenderer leg1, ModelScaleRenderer leg2, int textWidth, int textHeight) {
        super(base);

        this.base = base;
        this.leg1 = leg1;
        this.leg2 = leg2;

        if (base.isArmor)
            return;
        spider = new ModelRenderer(base);
        this.addChild(spider);

        float var1 = 0.0F;
        byte var2 = 15;
        spiderNeck = new ModelRenderer(base, 0, 0);
        spiderNeck.setTextureSize(64, 32);
        spiderNeck.addBox(-3.0F, -3.0F, -3.0F, 6, 6, 6, var1);
        spiderNeck.setRotationPoint(0.0F, (float) var2, 2.0F);
        spider.addChild(spiderNeck);

        spiderBody = new ModelRenderer(base, 0, 12);
        spiderBody.setTextureSize(64, 32);
        spiderBody.addBox(-5.0F, -4.0F, -6.0F, 10, 8, 12, var1);
        spiderBody.setRotationPoint(0.0F, (float) var2, 11.0F);
        spider.addChild(spiderBody);

        this.spiderLeg1 = new ModelRenderer(base, 18, 0);
        this.spiderLeg1.setTextureSize(64, 32);
        this.spiderLeg1.addBox(-15.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg1.setRotationPoint(-4.0F, (float) var2, 4.0F);
        spider.addChild(spiderLeg1);

        this.spiderLeg2 = new ModelRenderer(base, 18, 0);
        this.spiderLeg2.setTextureSize(64, 32);
        this.spiderLeg2.addBox(-1.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg2.setRotationPoint(4.0F, (float) var2, 4.0F);
        spider.addChild(spiderLeg2);

        this.spiderLeg3 = new ModelRenderer(base, 18, 0);
        this.spiderLeg3.setTextureSize(64, 32);
        this.spiderLeg3.addBox(-15.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg3.setRotationPoint(-4.0F, (float) var2, 3.0F);
        spider.addChild(spiderLeg3);

        this.spiderLeg4 = new ModelRenderer(base, 18, 0);
        this.spiderLeg4.setTextureSize(64, 32);
        this.spiderLeg4.addBox(-1.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg4.setRotationPoint(4.0F, (float) var2, 3.0F);
        spider.addChild(spiderLeg4);

        this.spiderLeg5 = new ModelRenderer(base, 18, 0);
        this.spiderLeg5.setTextureSize(64, 32);
        this.spiderLeg5.addBox(-15.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg5.setRotationPoint(-4.0F, (float) var2, 2.0F);
        spider.addChild(spiderLeg5);

        this.spiderLeg6 = new ModelRenderer(base, 18, 0);
        this.spiderLeg6.setTextureSize(64, 32);
        this.spiderLeg6.addBox(-1.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg6.setRotationPoint(4.0F, (float) var2, 2.0F);
        spider.addChild(spiderLeg6);

        this.spiderLeg7 = new ModelRenderer(base, 18, 0);
        this.spiderLeg7.setTextureSize(64, 32);
        this.spiderLeg7.addBox(-15.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg7.setRotationPoint(-4.0F, (float) var2, 1.0F);
        spider.addChild(spiderLeg7);

        this.spiderLeg8 = new ModelRenderer(base, 18, 0);
        this.spiderLeg8.setTextureSize(64, 32);
        this.spiderLeg8.addBox(-1.0F, -1.0F, -1.0F, 16, 2, 2, var1);
        this.spiderLeg8.setRotationPoint(4.0F, (float) var2, 1.0F);
        spider.addChild(spiderLeg8);


        int zOffset = 10;
        float yOffset = 7f;
        horse = new ModelRenderer(base);
        this.addChild(horse);

        ModelRenderer body = new ModelRenderer(base, 0, 34);
        body.setTextureSize(128, 128);
        body.addBox(-5.0F, -8.0F, -19.0F, 10, 10, 24);
        body.setRotationPoint(0.0F, 11.0F + yOffset, 9.0F + zOffset);
        horse.addChild(body);

        this.backLeftLeg = new ModelRenderer(base, 78, 29);
        this.backLeftLeg.setTextureSize(128, 128);
        this.backLeftLeg.addBox(-2.5F, -2.0F, -2.5F, 4, 9, 5);
        this.backLeftLeg.setRotationPoint(4.0F, 9.0F + yOffset, 11.0F + zOffset);
        horse.addChild(backLeftLeg);
        this.backLeftShin = new ModelRenderer(base, 78, 43);
        this.backLeftShin.setTextureSize(128, 128);
        this.backLeftShin.addBox(-2.0F, 0.0F, -1.5F, 3, 5, 3);
        this.backLeftShin.setRotationPoint(0F, 7.0F, 0);
        backLeftLeg.addChild(backLeftShin);
        this.backLeftHoof = new ModelRenderer(base, 78, 51);
        this.backLeftHoof.setTextureSize(128, 128);
        this.backLeftHoof.addBox(-2.5F, 5.1F, -2.0F, 4, 3, 4);
        this.backLeftHoof.setRotationPoint(0F, 7.0F, 0);
        backLeftLeg.addChild(backLeftHoof);

        this.backRightLeg = new ModelRenderer(base, 96, 29);
        this.backRightLeg.setTextureSize(128, 128);
        this.backRightLeg.addBox(-1.5F, -2.0F, -2.5F, 4, 9, 5);
        this.backRightLeg.setRotationPoint(-4.0F, 9.0F + yOffset, 11.0F + zOffset);
        horse.addChild(backRightLeg);
        this.backRightShin = new ModelRenderer(base, 96, 43);
        this.backRightShin.setTextureSize(128, 128);
        this.backRightShin.addBox(-1.0F, 0.0F, -1.5F, 3, 5, 3);
        this.backRightShin.setRotationPoint(0F, 7, 0);
        backRightLeg.addChild(backRightShin);
        this.backRightHoof = new ModelRenderer(base, 96, 51);
        this.backRightHoof.setTextureSize(128, 128);
        this.backRightHoof.addBox(-1.5F, 5.1F, -2.0F, 4, 3, 4);
        this.backRightHoof.setRotationPoint(0F, 7, 0);
        backRightLeg.addChild(backRightHoof);

        this.frontLeftLeg = new ModelRenderer(base, 44, 29);
        this.frontLeftLeg.setTextureSize(128, 128);
        this.frontLeftLeg.addBox(-1.9F, -1.0F, -2.1F, 3, 8, 4);
        this.frontLeftLeg.setRotationPoint(4.0F, 9.0F + yOffset, -8.0F + zOffset);
        horse.addChild(frontLeftLeg);
        this.frontLeftShin = new ModelRenderer(base, 44, 41);
        this.frontLeftShin.setTextureSize(128, 128);
        this.frontLeftShin.addBox(-1.9F, 0.0F, -1.6F, 3, 5, 3);
        this.frontLeftShin.setRotationPoint(0F, 7.0F, 0F);
        frontLeftLeg.addChild(frontLeftShin);
        this.frontLeftHoof = new ModelRenderer(base, 44, 51);
        this.frontLeftHoof.setTextureSize(128, 128);
        this.frontLeftHoof.addBox(-2.4F, 5.1F, -2.1F, 4, 3, 4);
        this.frontLeftHoof.setRotationPoint(.0F, 7.0F, 0F);
        frontLeftLeg.addChild(frontLeftHoof);

        this.frontRightLeg = new ModelRenderer(base, 60, 29);
        this.frontRightLeg.setTextureSize(128, 128);
        this.frontRightLeg.addBox(-1.1F, -1.0F, -2.1F, 3, 8, 4);
        this.frontRightLeg.setRotationPoint(-4.0F, 9.0F + yOffset, -8.0F + zOffset);
        horse.addChild(frontRightLeg);
        this.frontRightShin = new ModelRenderer(base, 60, 41);
        this.frontRightShin.setTextureSize(128, 128);
        this.frontRightShin.addBox(-1.1F, 0.0F, -1.6F, 3, 5, 3);
        this.frontRightShin.setRotationPoint(0F, 7, 0);
        frontRightLeg.addChild(frontRightShin);
        this.frontRightHoof = new ModelRenderer(base, 60, 51);
        this.frontRightHoof.setTextureSize(128, 128);
        this.frontRightHoof.addBox(-1.6F, 5.1F, -2.1F, 4, 3, 4);
        this.frontRightHoof.setRotationPoint(0F, 7, 0);
        frontRightLeg.addChild(frontRightHoof);

        naga = new ModelNagaLegs(base);
        this.addChild(naga);

        // Add Mermaid Legs
        mermaid = new ModelMermaidLegs(base);
        mermaid2 = new ModelMermaidLegs2(base);
        this.addChild(mermaid);
        this.addChild(mermaid2);

        boolean mirror = false;
        if (textHeight != textWidth) {
            mirror = true;
        }

        digitigrade = new ModelDigitigradeLegs(base, mirror, textWidth, textHeight);

        this.addChild(digitigrade);
    }

    public void setRotation(ModelRenderer model, float x, float y, float z) {
        model.rotateAngleX = x;
        model.rotateAngleY = y;
        model.rotateAngleZ = z;
    }

    public void setRotationAngles(float limbSwing, float limbSwingAmount, float par3, float par4, float par5, float par6, Entity entity) {
        if (this.entity == null) return;

        ModelPartData part = this.entity.modelData.legParts;
        rotationPointX = 0;
        rotationPointZ = 0;
        rotationPointY = 0;

        if (base.isArmor)
            return;
        if (part.type == 2) {
            this.rotateAngleX = 0;
            spiderBody.rotationPointY = 15;
            spiderBody.rotationPointZ = 11;
            spiderNeck.rotateAngleX = 0;

            float var8 = ((float) Math.PI / 4F);
            this.spiderLeg1.rotateAngleZ = -var8;
            this.spiderLeg2.rotateAngleZ = var8;
            this.spiderLeg3.rotateAngleZ = -var8 * 0.74F;
            this.spiderLeg4.rotateAngleZ = var8 * 0.74F;
            this.spiderLeg5.rotateAngleZ = -var8 * 0.74F;
            this.spiderLeg6.rotateAngleZ = var8 * 0.74F;
            this.spiderLeg7.rotateAngleZ = -var8;
            this.spiderLeg8.rotateAngleZ = var8;
            float var9 = -0.0F;
            float var10 = 0.3926991F;
            this.spiderLeg1.rotateAngleY = var10 * 2.0F + var9;
            this.spiderLeg2.rotateAngleY = -var10 * 2.0F - var9;
            this.spiderLeg3.rotateAngleY = var10 * 1.0F + var9;
            this.spiderLeg4.rotateAngleY = -var10 * 1.0F - var9;
            this.spiderLeg5.rotateAngleY = -var10 * 1.0F + var9;
            this.spiderLeg6.rotateAngleY = var10 * 1.0F - var9;
            this.spiderLeg7.rotateAngleY = -var10 * 2.0F + var9;
            this.spiderLeg8.rotateAngleY = var10 * 2.0F - var9;
            float var11 = -(MathHelper.cos(limbSwing * 0.6662F * 2.0F + 0.0F) * 0.4F) * limbSwingAmount;
            float var12 = -(MathHelper.cos(limbSwing * 0.6662F * 2.0F + (float) Math.PI) * 0.4F) * limbSwingAmount;
            float var13 = -(MathHelper.cos(limbSwing * 0.6662F * 2.0F + ((float) Math.PI / 2F)) * 0.4F) * limbSwingAmount;
            float var14 = -(MathHelper.cos(limbSwing * 0.6662F * 2.0F + ((float) Math.PI * 3F / 2F)) * 0.4F) * limbSwingAmount;
            float var15 = Math.abs(MathHelper.sin(limbSwing * 0.6662F + 0.0F) * 0.4F) * limbSwingAmount;
            float var16 = Math.abs(MathHelper.sin(limbSwing * 0.6662F + (float) Math.PI) * 0.4F) * limbSwingAmount;
            float var17 = Math.abs(MathHelper.sin(limbSwing * 0.6662F + ((float) Math.PI / 2F)) * 0.4F) * limbSwingAmount;
            float var18 = Math.abs(MathHelper.sin(limbSwing * 0.6662F + ((float) Math.PI * 3F / 2F)) * 0.4F) * limbSwingAmount;
            this.spiderLeg1.rotateAngleY += var11;
            this.spiderLeg2.rotateAngleY += -var11;
            this.spiderLeg3.rotateAngleY += var12;
            this.spiderLeg4.rotateAngleY += -var12;
            this.spiderLeg5.rotateAngleY += var13;
            this.spiderLeg6.rotateAngleY += -var13;
            this.spiderLeg7.rotateAngleY += var14;
            this.spiderLeg8.rotateAngleY += -var14;
            this.spiderLeg1.rotateAngleZ += var15;
            this.spiderLeg2.rotateAngleZ += -var15;
            this.spiderLeg3.rotateAngleZ += var16;
            this.spiderLeg4.rotateAngleZ += -var16;
            this.spiderLeg5.rotateAngleZ += var17;
            this.spiderLeg6.rotateAngleZ += -var17;
            this.spiderLeg7.rotateAngleZ += var18;
            this.spiderLeg8.rotateAngleZ += -var18;


            if (base.isSneak) {
                rotationPointZ = 5;
                rotationPointY = -1;
                spiderBody.rotationPointY = 16;
                spiderBody.rotationPointZ = 10;
                spiderNeck.rotateAngleX = (float) (Math.PI / -8);
            }
            if (base.isSleeping(entity) || this.entity.currentAnimation == EnumAnimation.CRAWLING) {
                rotationPointY = 12 * this.entity.modelData.modelScale.legs.scaleY;
                rotationPointZ = 15 * this.entity.modelData.modelScale.legs.scaleY;

                this.rotateAngleX = (float) (Math.PI / -2);
            }
        } else if (part.type == 3) {
            this.frontLeftLeg.rotateAngleX = MathHelper.cos(limbSwing * 0.6662F) * .4F * limbSwingAmount;
            this.frontRightLeg.rotateAngleX = MathHelper.cos(limbSwing * 0.6662F + (float) Math.PI) * .4F * limbSwingAmount;
            this.backLeftLeg.rotateAngleX = MathHelper.cos(limbSwing * 0.6662F + (float) Math.PI) * .4F * limbSwingAmount;
            this.backRightLeg.rotateAngleX = MathHelper.cos(limbSwing * 0.6662F) * .4F * limbSwingAmount;
        } else if (part.type == 1) {
            naga.isRiding = base.isRiding;
            naga.isSleeping = base.isSleeping(entity);
            naga.isCrawling = this.entity.currentAnimation == EnumAnimation.CRAWLING;
            naga.isSneaking = base.isSneak;
            naga.setRotationAngles(limbSwing, limbSwingAmount, par3, par4, par5, par6, entity);
        } else if (part.type == 4 || part.type == 6) {
            mermaid.isRiding = base.isRiding;
            mermaid.isSleeping = base.isSleeping(entity);
            mermaid.isCrawling = this.entity.currentAnimation == EnumAnimation.CRAWLING;
            mermaid.isSneaking = base.isSneak;
            mermaid2.isRiding = base.isRiding;
            mermaid2.isSleeping = base.isSleeping(entity);
            mermaid2.isCrawling = this.entity.currentAnimation == EnumAnimation.CRAWLING;
            mermaid2.isSneaking = base.isSneak;
            mermaid.setRotationAngles(limbSwing, limbSwingAmount, par3, par4, par5, par6, entity);
            mermaid2.setRotationAngles(limbSwing, limbSwingAmount, par3, par4, par5, par6, entity);
        } else if (part.type == 5) {
            digitigrade.setRotationAngles(limbSwing, limbSwingAmount, par3, par4, par5, par6, entity);
        }
    }

    /**
     * Takes the special legs along with the biped's legs once an animation or a model rotation has moved those.
     * All of them move with the hips, half way between the two legs; digitigrade legs then follow a leg each.
     */
    public void followLegs(EntityCustomNpc npc) {
        int type = npc.modelData.legParts.type;
        FramePart right = base.getAnimatedPart(npc, EnumAnimationPart.RIGHT_LEG);
        FramePart left = base.getAnimatedPart(npc, EnumAnimationPart.LEFT_LEG);
        float[] hips = new float[3];
        for (int i = 0; i < 3; i++) {
            hips[i] = ((right == null ? 0 : right.prevPivots[i]) + (left == null ? 0 : left.prevPivots[i])) / 2;
        }
        // The horse is drawn at 0.9 of its size, which would shorten the way it moves
        float size = type == 3 ? 0.9f : 1;
        rotationPointX += hips[0] / size;
        rotationPointY += hips[1] / size;
        rotationPointZ += hips[2] / size;
        if (type == 5) {
            digitigrade.followLegs(npc, right, left, hips);
        }
    }

    @Override
    public void render(float par1) {
        if (!showModel || isHidden)
            return;
        ModelPartData part = entity.modelData.legParts;
        if (part.type < 0)
            return;
        GL11.glPushMatrix();
        if (part.type == 4)
            part.playerTexture = false;
        if (!base.isArmor) {
            if (!part.playerTexture) {
                ClientProxy.bindTexture(part.getResource());
                base.currentlyPlayerTexture = false;
            } else if (!base.currentlyPlayerTexture) {
                ClientProxy.bindTexture(entity.textureLocation);
                base.currentlyPlayerTexture = true;
            }
        }
        if (part.type == 0) {
            leg1.setConfig(config, x, y, z);
            leg1.render(par1);
            leg2.setConfig(config, -x, y, z);
            leg2.render(par1);
        }

        if (!base.isArmor) {
            naga.isHidden = part.type != 1;
            spider.isHidden = part.type != 2;
            horse.isHidden = part.type != 3;
            mermaid.isHidden = part.type != 4;
            mermaid2.isHidden = part.type != 6;
            digitigrade.isHidden = part.type != 5;

            if (!horse.isHidden) {
                x = 0;
                y *= 1.8f;
                GL11.glScalef(0.9f, 0.9f, 0.9f);
            } else if (!spider.isHidden) {
                x = 0;
                y *= 2f;
            } else if (!naga.isHidden) {
                x = 0;
                y *= 2f;
            } else if (!mermaid.isHidden || !mermaid2.isHidden || !digitigrade.isHidden) {
                x = 0;
                y *= 2f;
            }
        }
        boolean showColor = !base.isArmor && !base.isTintPass;
        if (showColor) {
            float red = (entity.modelData.legParts.color >> 16 & 255) / 255f;
            float green = (entity.modelData.legParts.color >> 8 & 255) / 255f;
            float blue = (entity.modelData.legParts.color & 255) / 255f;
            GL11.glColor4f(red, green, blue, base.alpha);
        }
        super.render(par1);
        if (showColor) {
            GL11.glColor4f(1, 1, 1, base.alpha);
        }
        GL11.glPopMatrix();

    }

    public void setData(EntityCustomNpc entity) {
        this.entity = entity;
    }
}
