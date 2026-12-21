package kamkeel.npcs.controllers.data.profile;

import kamkeel.npcs.controllers.sync.handlers.PlayerDataSyncHandler;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import noppes.npcs.controllers.data.PlayerData;
import noppes.npcs.controllers.data.PlayerTradeData;

import java.util.ArrayList;
import java.util.List;

public class CNPCData implements IProfileData {
    private static final String COMPANION_KEY = "PlayerCompanion";
    private static final String COMPANION_ID_KEY = "PlayerCompanionId";

    /** A slot saved before companions were shared still holds one; reading it would spawn a copy. */
    private static NBTTagCompound withoutCompanion(NBTTagCompound slot) {
        NBTTagCompound copy = (NBTTagCompound) slot.copy();
        copy.removeTag(COMPANION_KEY);
        return copy;
    }

    @Override
    public String getTagName() {
        return "CNPC+";
    }

    @Override
    public NBTTagCompound getCurrentNBT(EntityPlayer player) {
        PlayerData customNPCData = PlayerData.get(player);
        NBTTagCompound compound = customNPCData.getNBT();
        compound.removeTag(PlayerTradeData.NBT_KEY);
        // The companion is a live entity and belongs to the player, not to one profile
        compound.removeTag(COMPANION_KEY);
        compound.removeTag(COMPANION_ID_KEY);

        return compound;
    }

    @Override
    public void save(EntityPlayer player) {
        PlayerData customNPCData = PlayerData.get(player);
        customNPCData.save();
        PlayerDataSyncHandler.syncPlayerData((EntityPlayerMP) player, false);
    }

    @Override
    public void setNBT(EntityPlayer player, NBTTagCompound replace) {
        PlayerData customNPCData = PlayerData.get(player);

        NBTTagCompound sharedData = new NBTTagCompound();
        customNPCData.tradeData.writeToNBT(sharedData);
        int companionID = customNPCData.companionID;

        if (replace.hasNoTags()) {
            PlayerData newData = new PlayerData();
            newData.player = player;
            customNPCData.setNBT((NBTTagCompound) newData.getNBT().copy());
        } else {
            customNPCData.setNBT(withoutCompanion(replace));
        }

        customNPCData.tradeData.readFromNBT(sharedData);
        customNPCData.companionID = companionID;
        customNPCData.updateClient = true;
    }

    @Override
    public int getSwitchPriority() {
        return 0;
    }

    @Override
    public ProfileOperation verifySwitch(EntityPlayer player) {
        PlayerData playerData = PlayerData.get(player);
        if (playerData.partyUUID != null)
            return ProfileOperation.error("Cannot switch while in Party");

        if (playerData.abilityData.isExecutingAbility())
            return ProfileOperation.error("Cannot switch while performing an Ability");

        return ProfileOperation.success("");
    }

    @Override
    public List<ProfileInfoEntry> getInfo(EntityPlayer player, NBTTagCompound compound) {
        PlayerData playerData = new PlayerData();
        playerData.player = player;
        playerData.setNBT(withoutCompanion(compound));

        List<ProfileInfoEntry> info = new ArrayList<>();
        info.add(new ProfileInfoEntry("profile.info.quest.finished", 0x60fa57, playerData.questData.finishedQuests.size(), 0xFFFFFF));
        info.add(new ProfileInfoEntry("profile.info.quest.active", 0xf75336, playerData.questData.activeQuests.size(), 0xFFFFFF));
        info.add(new ProfileInfoEntry("profile.info.dialog.read", 0x47acf5, playerData.dialogData.dialogsRead.size(), 0xFFFFFF));
        return info;
    }
}
