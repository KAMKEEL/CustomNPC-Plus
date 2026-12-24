package noppes.npcs.client.model;

import kamkeel.npcs.addon.DBCAddon;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import noppes.npcs.AnimationMixinFunctions;
import java.nio.FloatBuffer;
import java.util.HashSet;
import java.util.Set;
import noppes.npcs.client.ClientCacheHandler;
import noppes.npcs.client.ClientEventHandler;
import noppes.npcs.constants.EnumAnimationPart;
import noppes.npcs.controllers.data.AnimationData;
import noppes.npcs.controllers.data.Frame;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.vector.Matrix4f;

public final class PlayerModelAnimation {
    /** Where the player's model stands and where the game puts its cape, while an animation holds its body. */
    private static final FloatBuffer MODEL_AT = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer CAPE_AT = BufferUtils.createFloatBuffer(16);
    private static boolean standing;

    private PlayerModelAnimation() {
    }

    public static Pose capture(ModelBiped model) {
        return new Pose(parts(model));
    }

    /**
     * Avoids snapshotting and reapplying six model parts for every visible
     * player when there is no animation capable of changing their pose.
     * DBC is kept on the compatibility path because its optional addon owns
     * its animation-active check inside applyRenderModel.
     */
    public static boolean shouldApply(Entity entity) {
        if (entity == null) {
            return false;
        }

        AnimationData data = ClientCacheHandler.playerAnimations.get(entity.getUniqueID());
        return data != null && data.animation != null && data.isActive()
            || DBCAddon.IsAvailable();
    }

    private static final Set<String> REPORTED = new HashSet<String>();

    public static void apply(ModelBiped model) {
        boolean applied = false;
        for (ModelRenderer part : parts(model)) {
            if (part != null && AnimationMixinFunctions.applyValues(part)) {
                applied = true;
            }
        }
        // Once per model class and outcome: whether the hook had an animation to put on.
        String key = model.getClass().getName() + (applied ? " applied" : " nothing");
        if (REPORTED.add(key)) {
            System.out.println("[CustomNPC+] Player animation on " + model.getClass().getName()
                + ": " + (applied ? "values applied" : "nothing to apply")
                + " (renderingPlayer=" + (ClientEventHandler.renderingPlayer != null)
                + ", renderingNpc=" + (ClientEventHandler.renderingNpc != null) + ")");
        }
    }

    /**
     * Remembers where the player's model stands, for {@link #hangCape} to put the cape on its body.
     */
    public static void standAt(EntityPlayer player) {
        AnimationData data = ClientCacheHandler.playerAnimations.get(player.getUniqueID());
        standing = data != null && data.animation != null && data.isActive()
            && ((Frame) data.animation.currentFrame()).frameParts.containsKey(EnumAnimationPart.BODY);
        if (standing) {
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, MODEL_AT);
        }
    }

    public static void standNowhere() {
        standing = false;
    }

    /**
     * The game hangs a player's cape from the model, so it stayed behind when an animation moved the body.
     * This puts the body's place under the one the game has just given the cape, which its caller pops.
     */
    public static void hangCape(ModelBiped model, float scale) {
        if (!standing || ClientEventHandler.renderingNpc != null) {
            return;
        }
        Matrix4f at = new Matrix4f();
        at.load(MODEL_AT);
        MODEL_AT.rewind();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, CAPE_AT);
        Matrix4f cape = new Matrix4f();
        cape.load(CAPE_AT);
        CAPE_AT.rewind();
        Matrix4f.mul(Matrix4f.invert(at, null), cape, cape).store(CAPE_AT);
        CAPE_AT.rewind();
        GL11.glLoadMatrix(MODEL_AT);
        model.bipedBody.postRender(scale);
        GL11.glMultMatrix(CAPE_AT);
    }

    private static ModelRenderer[] parts(ModelBiped model) {
        return new ModelRenderer[]{
            model.bipedHead,
            model.bipedBody,
            model.bipedRightArm,
            model.bipedLeftArm,
            model.bipedRightLeg,
            model.bipedLeftLeg
        };
    }

    public static final class Pose {
        private final ModelRenderer[] parts;
        private final float[][] values;

        private Pose(ModelRenderer[] parts) {
            this.parts = parts;
            this.values = new float[parts.length][6];
            for (int i = 0; i < parts.length; i++) {
                ModelRenderer part = parts[i];
                if (part == null) {
                    continue;
                }
                values[i][0] = part.rotationPointX;
                values[i][1] = part.rotationPointY;
                values[i][2] = part.rotationPointZ;
                values[i][3] = part.rotateAngleX;
                values[i][4] = part.rotateAngleY;
                values[i][5] = part.rotateAngleZ;
            }
        }

        public void restore() {
            for (int i = 0; i < parts.length; i++) {
                ModelRenderer part = parts[i];
                if (part == null) {
                    continue;
                }
                part.rotationPointX = values[i][0];
                part.rotationPointY = values[i][1];
                part.rotationPointZ = values[i][2];
                part.rotateAngleX = values[i][3];
                part.rotateAngleY = values[i][4];
                part.rotateAngleZ = values[i][5];
            }
        }
    }
}
