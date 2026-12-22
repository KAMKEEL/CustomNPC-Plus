package noppes.npcs.client.gui.player.modern;

import com.google.gson.JsonSyntaxException;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.GuiOpenEvent;
import noppes.npcs.config.ConfigExperimental;

import java.io.IOException;

public class BlurEventHandler {
    // True while the blur loaded here is the active shader, so no other shader is ever turned off
    private static boolean blurActive;

    @SubscribeEvent
    public void onGuiChange(GuiOpenEvent event) {
        if (!ConfigExperimental.ModernGuiSystem || Minecraft.getMinecraft().theWorld == null) {
            return;
        }
        EntityRenderer er = Minecraft.getMinecraft().entityRenderer;
        boolean modern = event.gui instanceof GuiModernDialogInteract || event.gui instanceof GuiModernQuestDialog;
        if (modern) {
            if (er.getShaderGroup() == null) {
                loadEffect(er, new ResourceLocation("customnpcs", "shaders/post/blur.json"));
                blurActive = er.getShaderGroup() != null;
            }
        } else if (blurActive) {
            blurActive = false;
            er.deactivateShader();
        }
    }

    public static void loadEffect(EntityRenderer er, ResourceLocation p_175069_1_) {
        if (er.theShaderGroup != null) {
            er.theShaderGroup.deleteShaderGroup();
        }
        Minecraft mc = Minecraft.getMinecraft();
        try {
            er.theShaderGroup = new ShaderGroup(mc.getTextureManager(), mc.getResourceManager(), mc.getFramebuffer(), p_175069_1_);
            er.theShaderGroup.createBindFramebuffers(mc.displayWidth, mc.displayHeight);
        } catch (IOException | JsonSyntaxException ignored) {
            er.theShaderGroup = null;
        }
    }
}
