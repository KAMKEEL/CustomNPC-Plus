package noppes.npcs.mixin;

import net.minecraft.client.model.ModelBiped;
import noppes.npcs.client.model.PlayerModelAnimation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelBiped.class)
public abstract class MixinModelBiped {

    @Inject(method = "renderCloak", at = @At("HEAD"))
    private void cnpc$hangFromBody(float scale, CallbackInfo callbackInfo) {
        PlayerModelAnimation.hangCape((ModelBiped) (Object) this, scale);
    }
}
