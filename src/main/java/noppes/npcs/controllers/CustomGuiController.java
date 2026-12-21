package noppes.npcs.controllers;

import io.netty.buffer.ByteBuf;
import kamkeel.npcs.network.PacketHandler;
import kamkeel.npcs.network.packets.data.large.GuiDataPacket;
import kamkeel.npcs.network.packets.data.script.ScriptOverlayDataPacket;
import kamkeel.npcs.util.ByteBufUtils;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagList;
import noppes.npcs.CustomNpcs;
import noppes.npcs.api.entity.IPlayer;
import noppes.npcs.api.item.IItemStack;
import noppes.npcs.constants.EnumGuiType;
import noppes.npcs.constants.EnumScriptType;
import noppes.npcs.containers.ContainerCustomGui;
import noppes.npcs.controllers.data.PlayerDataScript;
import noppes.npcs.scripted.NpcAPI;
import noppes.npcs.scripted.event.player.CustomGuiEvent;
import noppes.npcs.scripted.gui.ScriptGui;
import noppes.npcs.scripted.overlay.ScriptOverlay;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CustomGuiController {
    /** The gui each player's window held when the server shut it, until its close packet arrives. */
    private static final Map<UUID, ScriptGui> closedGuis = new ConcurrentHashMap<>();

    public CustomGuiController() {
    }

    public static void guiClosed(EntityPlayer player, ScriptGui gui) {
        if (gui != null) {
            closedGuis.put(player.getUniqueID(), gui);
        }
    }

    /**
     * The gui a close packet is about: the one the server shut for this player, or the one still
     * open when the client closed its screen alone. Null when the player had no custom gui.
     */
    public static ScriptGui takeClosedGui(EntityPlayer player) {
        ScriptGui closed = closedGuis.remove(player.getUniqueID());
        if (closed != null) {
            return closed;
        }
        return getOpenGui(player);
    }

    public static void openGui(IPlayer player, ScriptGui gui) {
        EntityPlayerMP entityPlayerMP = (EntityPlayerMP) player.getMCEntity();
        entityPlayerMP.openGui(CustomNpcs.instance, EnumGuiType.CustomGui.ordinal(), player.getWorld().getMCWorld(), gui.getSlots().size(), 0, 0);
        ((ContainerCustomGui) ((EntityPlayerMP) player.getMCEntity()).openContainer).setGui(gui, (EntityPlayer) player.getMCEntity());
        GuiDataPacket.sendGuiData((EntityPlayerMP) player.getMCEntity(), gui.toNBT());
    }

    public static boolean updateGui(IPlayer player, ScriptGui gui) {
        if (((EntityPlayerMP) player.getMCEntity()).openContainer instanceof ContainerCustomGui) {
            ((ContainerCustomGui) ((EntityPlayerMP) player.getMCEntity()).openContainer).setGui(gui, (EntityPlayer) player.getMCEntity());
            GuiDataPacket.sendGuiData((EntityPlayerMP) player.getMCEntity(), gui.toNBT());
            return true;
        } else {
            return false;
        }
    }

    public static void openOverlay(IPlayer player, ScriptOverlay gui) {
        PacketHandler.Instance.sendToPlayer(new ScriptOverlayDataPacket(gui.toNBT()), (EntityPlayerMP) player.getMCEntity());
    }

    public static boolean updateOverlay(IPlayer player, ScriptOverlay gui) {
        PacketHandler.Instance.sendToPlayer(new ScriptOverlayDataPacket(gui.toNBT()), (EntityPlayerMP) player.getMCEntity());
        return true;
    }

    static boolean checkGui(CustomGuiEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (!(player.openContainer instanceof ContainerCustomGui)) {
            return false;
        } else {
            return ((ContainerCustomGui) player.openContainer).customGui.getID() == event.gui.getID();
        }
    }

    public static IItemStack[] getSlotContents(EntityPlayer player) {
        IItemStack[] slotContents = new IItemStack[0];
        if (player.openContainer instanceof ContainerCustomGui) {
            ContainerCustomGui container = (ContainerCustomGui) player.openContainer;
            slotContents = new IItemStack[container.guiInventory.getSizeInventory()];

            for (int i = 0; i < container.guiInventory.getSizeInventory(); ++i) {
                slotContents[i] = NpcAPI.Instance().getIItemStack(container.guiInventory.getStackInSlot(i));
            }
        }

        return slotContents;
    }

    public static void onButton(CustomGuiEvent.ButtonEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (player != null) {
            ScriptGui gui = getOpenGui(player);
            if (checkGui(event) && gui != null) {
                gui.getScriptHandler(player).callScript(EnumScriptType.CUSTOM_GUI_BUTTON, event);
            }
        }
        NpcAPI.EVENT_BUS.post(event);
    }

    public static void onSlotChange(CustomGuiEvent.SlotEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (player != null) {
            ScriptGui gui = getOpenGui(player);
            if (checkGui(event) && gui != null) {
                gui.getScriptHandler(player).callScript(EnumScriptType.CUSTOM_GUI_SLOT, event);
            }
        }
        NpcAPI.EVENT_BUS.post(event);
    }

    public static boolean onSlotClick(CustomGuiEvent.SlotClickEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (player != null) {
            ScriptGui gui = getOpenGui(player);
            if (checkGui(event) && gui != null) {
                gui.getScriptHandler(player).callScript(EnumScriptType.CUSTOM_GUI_SLOT_CLICKED, event);
            }
        }
        return NpcAPI.EVENT_BUS.post(event);
    }

    public static void onCustomGuiUnfocused(CustomGuiEvent.UnfocusedEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (player != null) {
            ScriptGui gui = getOpenGui(player);
            if (checkGui(event) && gui != null) {
                gui.getScriptHandler(player).callScript(EnumScriptType.CUSTOM_GUI_TEXTFIELD, event);
            }
        }
        NpcAPI.EVENT_BUS.post(event);
    }

    public static void onScrollClick(CustomGuiEvent.ScrollEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (player != null) {
            ScriptGui gui = getOpenGui(player);
            if (checkGui(event) && gui != null) {
                gui.getScriptHandler(player).callScript(EnumScriptType.CUSTOM_GUI_SCROLL, event);
            }
        }
        NpcAPI.EVENT_BUS.post(event);
    }

    public static void onClose(CustomGuiEvent.CloseEvent event) {
        EntityPlayer player = (EntityPlayer) event.player.getMCEntity();
        if (player != null) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(player);
            handler.callScript(EnumScriptType.CUSTOM_GUI_CLOSED, event);
        }
        NpcAPI.EVENT_BUS.post(event);
    }

    public static ScriptGui getOpenGui(EntityPlayer player) {
        return player.openContainer instanceof ContainerCustomGui ? ((ContainerCustomGui) player.openContainer).customGui : null;
    }

    public static String[] readScrollSelection(ByteBuf buffer) {
        try {
            NBTTagList list = ByteBufUtils.readNBT(buffer).getTagList("selection", 8);
            String[] selection = new String[list.tagCount()];

            for (int i = 0; i < list.tagCount(); ++i) {
                selection[i] = list.getStringTagAt(i);
            }

            return selection;
        } catch (IOException var4) {
            var4.printStackTrace();
            return null;
        }
    }
}
