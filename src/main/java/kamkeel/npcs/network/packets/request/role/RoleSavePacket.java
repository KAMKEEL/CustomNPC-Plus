package kamkeel.npcs.network.packets.request.role;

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
import net.minecraft.nbt.NBTTagCompound;
import noppes.npcs.CustomNpcsPermissions;
import noppes.npcs.roles.RoleFollower;
import noppes.npcs.roles.RoleTrader;

import java.io.IOException;

public final class RoleSavePacket extends AbstractPacket {
    public static String packetName = "Request|RoleSave";

    private NBTTagCompound compound;

    public RoleSavePacket() {
    }

    public RoleSavePacket(NBTTagCompound compound) {
        this.compound = compound;
    }

    @Override
    public Enum getType() {
        return EnumRequestPacket.RoleSave;
    }

    @Override
    public PacketChannel getChannel() {
        return PacketHandler.REQUEST_PACKET;
    }

    @Override
    public CustomNpcsPermissions.Permission getPermission() {
        return CustomNpcsPermissions.NPC_ADVANCED_ROLE;
    }

    @Override
    public boolean needsNPC() {
        return true;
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

        if (!PacketUtil.verifyItemPacket(packetName, EnumItemPacketType.WAND, player))
            return;

        NBTTagCompound roleCompound = ByteBufUtils.readNBT(in);
        boolean hired = npc.roleInterface instanceof RoleFollower && ((RoleFollower) npc.roleInterface).hasOwner();
        if (npc.roleInterface instanceof RoleTrader) {
            // An admin edit wins over the linked market; the market is written from it afterwards.
            ((RoleTrader) npc.roleInterface).readFromNBT(roleCompound, false);
        } else {
            npc.roleInterface.readFromNBT(roleCompound);
        }
        // The dismiss button freed only the client's copy
        if (hired && !((RoleFollower) npc.roleInterface).hasOwner())
            npc.roleInterface.killed();
        npc.updateClient = true;
    }
}
