package noppes.npcs.controllers;

import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.packets.data.large.GuiDataPacket;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import noppes.npcs.CustomNpcs;
import noppes.npcs.LogWriter;
import noppes.npcs.api.handler.ITagHandler;
import noppes.npcs.api.handler.data.ITag;
import noppes.npcs.controllers.data.Tag;

import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

public class TagController implements ITagHandler {
    public HashMap<Integer, Tag> tags;
    private static TagController instance;

    private int lastUsedID = 0;

    public TagController() {
        instance = this;
        tags = new HashMap<Integer, Tag>();
        loadTags();
//		if(tags.isEmpty()){
//			// TO-DO
//			tags.put(0,new Faction(0,"Friendly", 0x00DD00, 2000));
//			tags.put(1,new Faction(1,"Neutral", 0xF2DD00, 1000));
//			tags.put(2,new Faction(2,"Aggressive", 0xDD0000, 0));
//		}
    }

    public static TagController getInstance() {
        return instance;
    }

    private void loadTags() {

        File saveDir = CustomNpcs.getWorldSaveDirectory();
        if (saveDir == null) {
            return;
        }
        try {
            File file = new File(saveDir, "tags.dat");
            if (file.exists()) {
                loadTagsFile(file);
            }
        } catch (Exception e) {
            try {
                File file = new File(saveDir, "tags.dat_old");
                if (file.exists()) {
                    loadTagsFile(file);
                }

            } catch (Exception ee) {
            }
        }
    }

    private void loadTagsFile(File file) throws IOException {
        DataInputStream var1 = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(file))));
        loadTags(var1);
        var1.close();
    }

    public void loadTags(DataInputStream stream) throws IOException {
        HashMap<Integer, Tag> tags = new HashMap<Integer, Tag>();
        HashMap<UUID, Integer> tagUUIDs = new HashMap<UUID, Integer>();
        NBTTagCompound nbttagcompound1 = CompressedStreamTools.read(stream);
        lastUsedID = nbttagcompound1.getInteger("lastID");
        NBTTagList list = nbttagcompound1.getTagList("NPCTags", 10);

        if (list != null) {
            for (int i = 0; i < list.tagCount(); i++) {
                NBTTagCompound nbttagcompound = list.getCompoundTagAt(i);
                Tag tag = new Tag();
                try {
                    tag.readNBT(nbttagcompound);
                } catch (IllegalArgumentException e) {
                    LogWriter.error("Skipping tag " + i + " in tags.dat, its Uuid is not a uuid", e);
                    continue;
                }
                tags.put(tag.id, tag);
                tagUUIDs.put(tag.uuid, tag.id);
            }
        }
        this.tags = tags;
    }

    public NBTTagCompound getNBT() {
        NBTTagList list = new NBTTagList();
        for (int slot : tags.keySet()) {
            Tag tag = tags.get(slot);
            NBTTagCompound nbtfactions = new NBTTagCompound();
            tag.writeNBT(nbtfactions);
            list.appendTag(nbtfactions);
        }
        NBTTagCompound nbttagcompound = new NBTTagCompound();
        nbttagcompound.setInteger("lastID", lastUsedID);
        nbttagcompound.setTag("NPCTags", list);
        return nbttagcompound;
    }

    public void saveTags() {
        try {
            File saveDir = CustomNpcs.getWorldSaveDirectory();
            File file = new File(saveDir, "tags.dat_new");
            File file1 = new File(saveDir, "tags.dat_old");
            File file2 = new File(saveDir, "tags.dat");
            CompressedStreamTools.writeCompressed(getNBT(), new FileOutputStream(file));
            if (file1.exists()) {
                file1.delete();
            }
            file2.renameTo(file1);
            if (file2.exists()) {
                file2.delete();
            }
            file.renameTo(file2);
            if (file.exists()) {
                file.delete();
            }
        } catch (Exception e) {
            LogWriter.except(e);
        }
    }

    public Tag get(int tagSlot) {
        return tags.get(tagSlot);
    }

    public List<ITag> list() {
        return new ArrayList(this.tags.values());
    }

    public void saveTag(Tag tag) {

        if (tag.id < 0) {
            tag.id = getUnusedId();
            while (hasName(tag.name))
                tag.name += "_";
        } else {
            Tag existing = tags.get(tag.id);
            if (existing != null && !existing.name.equals(tag.name))
                while (hasName(tag.name))
                    tag.name += "_";
        }
        tags.remove(tag.id);
        tags.put(tag.id, tag);
        saveTags();
    }

    public Tag create(Tag tag) {
        this.saveTag(tag);
        return tag;
    }

    public Tag create(String name, int color) {
        Tag tag = new Tag();
        tag.name = name;
        tag.color = color;
        this.saveTag(tag);
        return tag;
    }

    public int getUnusedId() {
        if (lastUsedID == 0) {
            for (int catid : tags.keySet())
                if (catid > lastUsedID)
                    lastUsedID = catid;
        }
        lastUsedID++;
        return lastUsedID;
    }

    public ITag delete(int id) {
        if (id >= 0 && this.tags.size() > 1) {
            Tag tag = (Tag) this.tags.remove(id);
            saveTags();
            if (tag == null) {
                return null;
            } else {
                this.saveTags();
                tag.id = -1;
                return tag;
            }
        } else {
            return null;
        }
    }

    public boolean hasName(String newName) {
        if (newName.trim().isEmpty())
            return true;
        for (Tag tag : tags.values())
            if (tag.name.equals(newName))
                return true;
        return false;
    }

    public Tag getTagFromName(String tagname) {
        Tag ignoreCase = null;
        for (Map.Entry<Integer, Tag> entryTag : TagController.getInstance().tags.entrySet()) {
            Tag tag = entryTag.getValue();
            if (tag.name.equals(tagname)) {
                return tag;
            }
            if (ignoreCase == null && tag.name.equalsIgnoreCase(tagname)) {
                ignoreCase = tag;
            }
        }
        return ignoreCase;
    }

    public Tag getTagFromUUID(UUID uuid) {
        for (Map.Entry<Integer, Tag> entryTag : TagController.getInstance().tags.entrySet()) {
            if (entryTag.getValue().uuid.equals(uuid)) {
                return entryTag.getValue();
            }
        }
        return null;
    }

    public String[] getNames() {
        String[] names = new String[tags.size()];
        int i = 0;
        for (Tag tag : tags.values()) {
            names[i] = tag.name.toLowerCase();
            i++;
        }
        return names;
    }

    public HashSet<Tag> getAllTags() {
        return new HashSet<Tag>(this.tags.values());
    }

    /**
     * Write a set of tag UUIDs to an NBT compound under the given key.
     */
    public static void writeTagUUIDs(NBTTagCompound compound, String key, HashSet<UUID> tagUUIDs) {
        if (tagUUIDs != null && !tagUUIDs.isEmpty()) {
            NBTTagList list = new NBTTagList();
            for (UUID uuid : tagUUIDs) {
                list.appendTag(new NBTTagString(uuid.toString()));
            }
            compound.setTag(key, list);
        }
    }

    /**
     * Read a set of tag UUIDs from an NBT compound under the given key.
     */
    public static HashSet<UUID> readTagUUIDs(NBTTagCompound compound, String key) {
        HashSet<UUID> uuids = new HashSet<>();
        if (compound.hasKey(key)) {
            NBTTagList list = compound.getTagList(key, 8);
            for (int i = 0; i < list.tagCount(); i++) {
                try {
                    uuids.add(UUID.fromString(list.getStringTagAt(i)));
                } catch (IllegalArgumentException ignored) {}
            }
        }
        return uuids;
    }

    /**
     * Remove invalid tag UUIDs (those not in the tag registry).
     */
    public static void validateTagUUIDs(HashSet<UUID> tagUUIDs) {
        TagController tc = getInstance();
        if (tc == null) return;
        tagUUIDs.removeIf(uuid -> tc.getTagFromUUID(uuid) == null);
    }

    /**
     * Build and send a CategoryTagMap GuiData packet for a set of items.
     * @param player the target player
     * @param itemTags map of item name -> tag UUIDs (only validated tags are sent)
     */
    public static void sendCategoryTagMap(EntityPlayerMP player, HashMap<String, HashSet<UUID>> itemTags) {
        NBTTagCompound compound = new NBTTagCompound();
        NBTTagList entries = new NBTTagList();
        TagController tc = getInstance();
        for (Map.Entry<String, HashSet<UUID>> entry : itemTags.entrySet()) {
            HashSet<UUID> valid = new HashSet<>();
            for (UUID uuid : entry.getValue()) {
                if (tc != null && tc.getTagFromUUID(uuid) != null) {
                    valid.add(uuid);
                }
            }
            if (!valid.isEmpty()) {
                NBTTagCompound itemEntry = new NBTTagCompound();
                itemEntry.setString("Name", entry.getKey());
                writeTagUUIDs(itemEntry, "Tags", valid);
                entries.appendTag(itemEntry);
            }
        }
        compound.setTag("CategoryTagMap", entries);
        GuiDataPacket.sendGuiData(player, compound);
    }
}
