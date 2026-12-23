package noppes.npcs.items;

import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import net.minecraft.entity.Entity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IIcon;
import noppes.npcs.CustomItems;

public class ItemNpcArmor extends ItemArmor {

    private String texture;

    public ItemNpcArmor(int par1, ArmorMaterial par2EnumArmorMaterial, int par4, String texture) {
        super(par2EnumArmorMaterial, 0, par4);
        this.texture = texture;
        setCreativeTab(CustomItems.tabArmor);
    }


    @Override
    public String getArmorTexture(ItemStack stack, Entity entity, int slot, String type) {
        if (armorType == 2)
            return "customnpcs:textures/armor/" + texture + "_2.png";
        return "customnpcs:textures/armor/" + texture + "_1.png";
    }


    // A cloth piece draws two passes, and ItemArmor gives the second leather's overlay icon.
    // Draw the piece's own icon instead, as ItemSkirt and ItemNpcArmorColorable do.
    @Override
    @SideOnly(Side.CLIENT)
    public IIcon getIconFromDamageForRenderPass(int damage, int pass) {
        return this.getIconFromDamage(damage);
    }

    @Override
    public Item setUnlocalizedName(String name) {
        GameRegistry.registerItem(this, name);
        return super.setUnlocalizedName(name);
    }
}
