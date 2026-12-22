package kamkeel.npcs.network.packets.request;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;
import kamkeel.npcs.network.AbstractPacket;
import kamkeel.npcs.network.PacketChannel;
import kamkeel.npcs.network.PacketClient;
import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.PacketUtil;
import kamkeel.npcs.network.enums.EnumItemPacketType;
import kamkeel.npcs.network.enums.EnumRequestPacket;
import kamkeel.npcs.util.ByteBufUtils;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MathHelper;
import noppes.npcs.CustomNpcsPermissions;
import noppes.npcs.NBTTags;
import noppes.npcs.ServerEventsHandler;
import noppes.npcs.config.ConfigScript;
import noppes.npcs.controllers.ServerCloneController;
import noppes.npcs.entity.EntityNPCInterface;

import java.io.IOException;

public final class MountPacket extends AbstractPacket {
    public static final String packetName = "Request|MountPacket";

    private Action action;
    private NBTTagCompound compound;
    private String cloneName;
    private int cloneTab;

    public MountPacket() {
    }

    public MountPacket(Action action, NBTTagCompound nbtTagCompound) {
        this.action = action;
        this.compound = nbtTagCompound;
    }


    @Override
    public Enum getType() {
        return EnumRequestPacket.MountPacket;
    }

    @Override
    public PacketChannel getChannel() {
        return PacketHandler.REQUEST_PACKET;
    }


    @Override
    public CustomNpcsPermissions.Permission getPermission() {
        return CustomNpcsPermissions.TOOL_MOUNTER;
    }

    @SideOnly(Side.CLIENT)
    @Override
    public void sendData(ByteBuf out) throws IOException {
        out.writeInt(action.ordinal());
        if (action == Action.Spawn)
            ByteBufUtils.writeNBT(out, this.compound);
        if (action == Action.ServerClone) {
            ByteBufUtils.writeString(out, this.cloneName);
            out.writeInt(this.cloneTab);
        }
    }

    @Override
    public void receiveData(ByteBuf in, EntityPlayer player) throws IOException {
        if (!(player instanceof EntityPlayerMP))
            return;

        if (!PacketUtil.verifyItemPacket(packetName, EnumItemPacketType.MOUNTER, player))
            return;

        Entity mounted = ServerEventsHandler.mounted.get(player.getUniqueID());
        if (mounted == null)
            return;

        MountPacket.Action requestedAction = MountPacket.Action.values()[in.readInt()];
        switch (requestedAction) {
            case Player:
                player.mountEntity(mounted);
                break;
            case Spawn:
                Entity entity = EntityList.createEntityFromNBT(ByteBufUtils.readNBT(in), player.worldObj);
                if (entity == null)
                    return;
                disableScripts(entity, player);
                player.worldObj.spawnEntityInWorld(entity);
                entity.mountEntity(mounted);
                break;
            case ServerClone:
                NBTTagCompound clone = ServerCloneController.Instance.getCloneData(player, ByteBufUtils.readString(in), in.readInt());
                if (clone == null)
                    return;
                clone.setTag("Pos", NBTTags.nbtDoubleList(MathHelper.floor_double(mounted.posX) + 0.5, MathHelper.floor_double(mounted.posY) + 1, MathHelper.floor_double(mounted.posZ) + 0.5));
                Entity cloned = EntityList.createEntityFromNBT(clone, player.worldObj);
                if (cloned == null)
                    return;
                disableScripts(cloned, player);
                player.worldObj.spawnEntityInWorld(cloned);
                cloned.mountEntity(mounted);
                break;
        }
    }

    // As SpawnMobPacket does: a player who may not script cannot bring scripts in on a mount.
    private static void disableScripts(Entity entity, EntityPlayer player) {
        if (entity instanceof EntityNPCInterface && !ConfigScript.canScript(player, CustomNpcsPermissions.SCRIPT)) {
            ((EntityNPCInterface) entity).script.setEnabled(false);
        }
    }

    public static void Player() {
        PacketClient.sendClient(new MountPacket(Action.Player, new NBTTagCompound()));
    }

    public static void Spawn(NBTTagCompound compound) {
        PacketClient.sendClient(new MountPacket(Action.Spawn, compound));
    }

    public static void ServerClone(String name, int tab) {
        MountPacket packet = new MountPacket(Action.ServerClone, new NBTTagCompound());
        packet.cloneName = name;
        packet.cloneTab = tab;
        PacketClient.sendClient(packet);
    }

    private enum Action {
        Player,
        Spawn,
        ServerClone,
    }
}
