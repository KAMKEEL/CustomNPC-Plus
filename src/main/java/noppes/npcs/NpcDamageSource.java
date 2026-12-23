package noppes.npcs;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EntityDamageSource;
import net.minecraft.util.IChatComponent;

public class NpcDamageSource extends EntityDamageSource {

    public NpcDamageSource(String par1Str, Entity par2Entity) {
        super(par1Str, par2Entity);
    }

    @Override
    public boolean isDifficultyScaled() {
        return false;
    }

    /**
     * Energy can outlive its owner. The game names the attacker without checking there is one.
     */
    @Override
    public IChatComponent func_151519_b(EntityLivingBase victim) {
        if (damageSourceEntity == null) {
            return new ChatComponentTranslation("death.attack.magic", victim.func_145748_c_());
        }
        return super.func_151519_b(victim);
    }
}
