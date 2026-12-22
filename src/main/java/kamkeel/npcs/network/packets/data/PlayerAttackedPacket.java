package kamkeel.npcs.network.packets.data;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;
import kamkeel.npcs.network.AbstractPacket;
import kamkeel.npcs.network.PacketChannel;
import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.enums.EnumDataPacket;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;

import java.io.IOException;

/**
 * Tells clients a player just attacked, so an animation's "while attacking" rule holds there too.
 */
public final class PlayerAttackedPacket extends AbstractPacket {
    public static final String packetName = "Data|PlayerAttacked";

    private int entityID;

    public PlayerAttackedPacket() {
    }

    public PlayerAttackedPacket(int entityID) {
        this.entityID = entityID;
    }

    @Override
    public Enum getType() {
        return EnumDataPacket.PLAYER_ATTACKED;
    }

    @Override
    public PacketChannel getChannel() {
        return PacketHandler.DATA_PACKET;
    }

    @Override
    public void sendData(ByteBuf out) throws IOException {
        out.writeInt(this.entityID);
    }

    @SideOnly(Side.CLIENT)
    @Override
    public void receiveData(ByteBuf in, EntityPlayer player) throws IOException {
        Entity entity = player.worldObj.getEntityByID(in.readInt());
        if (entity instanceof EntityPlayer && entity != player) {
            EntityLivingBase living = (EntityLivingBase) entity;
            living.setLastAttacker(living.getLastAttacker());
        }
    }
}
