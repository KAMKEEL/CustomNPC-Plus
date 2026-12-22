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

import java.io.IOException;

/**
 * Packet to stop a telegraph on the client following or turning.
 * Sent when the ability commits, so a kept telegraph stays where it will hit.
 */
public final class TelegraphLockPacket extends AbstractPacket {
    public static final String packetName = "Data|TelegraphLock";

    private String instanceId;

    public TelegraphLockPacket() {
    }

    public TelegraphLockPacket(String instanceId) {
        this.instanceId = instanceId;
    }

    @Override
    public Enum getType() {
        return EnumDataPacket.TELEGRAPH_LOCK;
    }

    @Override
    public PacketChannel getChannel() {
        return PacketHandler.DATA_PACKET;
    }

    @Override
    public void sendData(ByteBuf out) throws IOException {
        ByteBufUtils.writeString(out, instanceId);
    }

    @SideOnly(Side.CLIENT)
    @Override
    public void receiveData(ByteBuf in, EntityPlayer player) throws IOException {
        String id = ByteBufUtils.readString(in);
        if (id != null && TelegraphManager.ClientInstance != null) {
            TelegraphInstance instance = TelegraphManager.ClientInstance.getTelegraph(id);
            if (instance != null) {
                instance.lockPosition();
            }
        }
    }

    /**
     * Send lock to all players tracking an entity.
     */
    public static void sendToTracking(String instanceId, Entity entity) {
        PacketHandler.Instance.sendTracking(new TelegraphLockPacket(instanceId), entity);
    }
}
