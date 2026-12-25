package kamkeel.npcs.network.packets.data.telegraph;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;
import kamkeel.npcs.controllers.data.telegraph.TelegraphInstance;
import kamkeel.npcs.controllers.data.telegraph.TelegraphManager;
import kamkeel.npcs.network.AbstractPacket;
import kamkeel.npcs.network.PacketChannel;
import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.enums.EnumDataPacket;
import kamkeel.npcs.util.ByteBufUtils;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * Packet to update a telegraph a client already shows.
 * Sent when a script moves, follows with or locks a shown telegraph, so players see what the server holds.
 */
public final class TelegraphUpdatePacket extends AbstractPacket {
    public static final String packetName = "Data|TelegraphUpdate";

    private NBTTagCompound telegraphNBT;

    public TelegraphUpdatePacket() {
    }

    public TelegraphUpdatePacket(TelegraphInstance instance) {
        this.telegraphNBT = instance.writeNBT();
    }

    @Override
    public Enum getType() {
        return EnumDataPacket.TELEGRAPH_UPDATE;
    }

    @Override
    public PacketChannel getChannel() {
        return PacketHandler.DATA_PACKET;
    }

    @Override
    public void sendData(ByteBuf out) throws IOException {
        ByteBufUtils.writeNBT(out, telegraphNBT);
    }

    @SideOnly(Side.CLIENT)
    @Override
    public void receiveData(ByteBuf in, EntityPlayer player) throws IOException {
        NBTTagCompound nbt = ByteBufUtils.readNBT(in);
        if (nbt != null && TelegraphManager.ClientInstance != null) {
            TelegraphInstance instance = TelegraphManager.ClientInstance.getTelegraph(nbt.getString("instanceId"));
            if (instance != null) {
                instance.readNBT(nbt);
            }
        }
    }

    /**
     * Send the update to all players tracking the caster.
     */
    public static void sendToTracking(TelegraphInstance instance, Entity caster) {
        PacketHandler.Instance.sendTracking(new TelegraphUpdatePacket(instance), caster);
    }

    /**
     * Send the update to all players in the telegraph's dimension. Only a player who shows it changes anything.
     */
    public static void sendToDimension(TelegraphInstance instance) {
        PacketHandler.Instance.sendToDimension(new TelegraphUpdatePacket(instance), instance.getDimensionId());
    }
}
