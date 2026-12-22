package kamkeel.npcs.network.packets.request;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;
import kamkeel.npcs.network.AbstractPacket;
import kamkeel.npcs.network.PacketChannel;
import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.PacketUtil;
import kamkeel.npcs.network.enums.EnumItemPacketType;
import kamkeel.npcs.network.enums.EnumRequestPacket;
import kamkeel.npcs.util.ByteBufUtils;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import noppes.npcs.CustomItems;
import noppes.npcs.CustomNpcsPermissions;
import noppes.npcs.NoppesUtilServer;
import noppes.npcs.blocks.tiles.TileBorder;
import noppes.npcs.blocks.tiles.TileRedstoneBlock;
import noppes.npcs.blocks.tiles.TileWaypoint;

import java.io.IOException;

public final class TileEntitySavePacket extends AbstractPacket {
    public static final String packetName = "Request|TileEntitySave";

    private NBTTagCompound compound;

    public TileEntitySavePacket() {
    }

    public TileEntitySavePacket(NBTTagCompound compound) {
        this.compound = compound;
    }

    @Override
    public Enum getType() {
        return EnumRequestPacket.TileEntitySave;
    }

    @Override
    public PacketChannel getChannel() {
        return PacketHandler.REQUEST_PACKET;
    }

    @SideOnly(Side.CLIENT)
    @Override
    public void sendData(ByteBuf out) throws IOException {
        ByteBufUtils.writeNBT(out, this.compound);
    }

    @Override
    public void receiveData(ByteBuf in, EntityPlayer player) throws IOException {
        if (!(player instanceof EntityPlayerMP))
            return;

        NBTTagCompound compound = ByteBufUtils.readNBT(in);
        TileEntity tile = player.worldObj.getTileEntity(compound.getInteger("x"), compound.getInteger("y"), compound.getInteger("z"));

        // A placed waypoint opens its window with the waypoint still in hand.
        ItemStack held = player.inventory.getCurrentItem();
        boolean placingWaypoint = held != null && held.getItem() == Item.getItemFromBlock(CustomItems.waypoint)
            && tile instanceof TileWaypoint && inReach(player, tile);
        if (!placingWaypoint && !(PacketUtil.verifyItemPacket(packetName, player, EnumItemPacketType.WAND) && mayEdit(player, tile)))
            return;

        NoppesUtilServer.saveTileEntity((EntityPlayerMP) player, compound);
    }

    /**
     * Whether the player may read or write this block's settings, as clicking it with the wand allows.
     */
    public static boolean mayEdit(EntityPlayer player, TileEntity tile) {
        if (!inReach(player, tile))
            return false;
        if (tile instanceof TileWaypoint)
            return CustomNpcsPermissions.hasPermission(player, CustomNpcsPermissions.EDIT_WAYPOINT);
        if (tile instanceof TileRedstoneBlock)
            return CustomNpcsPermissions.hasPermission(player, CustomNpcsPermissions.EDIT_REDSTONE);
        return tile instanceof TileBorder;
    }

    private static boolean inReach(EntityPlayer player, TileEntity tile) {
        return tile != null && player.getDistanceSq(tile.xCoord + 0.5D, tile.yCoord + 0.5D, tile.zCoord + 0.5D) <= 64.0D;
    }
}
