package noppes.npcs;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import kamkeel.npcs.addon.DBCAddon;
import kamkeel.npcs.controllers.AbilityController;
import kamkeel.npcs.controllers.AttributeController;
import kamkeel.npcs.controllers.data.attribute.tracker.PlayerAttributeTracker;
import kamkeel.npcs.controllers.sync.handlers.PlayerAbilitySyncHelper;
import kamkeel.npcs.controllers.sync.handlers.PlayerDataSyncHandler;
import kamkeel.npcs.controllers.sync.handlers.PlayerEffectSyncHelper;
import kamkeel.npcs.controllers.data.ability.Ability;
import kamkeel.npcs.controllers.data.ability.type.AbilityCounter;
import kamkeel.npcs.controllers.data.ability.type.AbilityDefend;
import kamkeel.npcs.controllers.data.ability.type.AbilityDodge;
import kamkeel.npcs.controllers.data.ability.type.AbilityGuard;
import kamkeel.npcs.network.packets.data.ability.PlayerAbilitySyncPacket;
import kamkeel.npcs.controllers.data.ability.enums.AbilityPhase;
import kamkeel.npcs.util.AttributeAttackUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.EntityStruckByLightningEvent;
import net.minecraftforge.event.entity.PlaySoundAtEntityEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AchievementEvent;
import net.minecraftforge.event.entity.player.ArrowLooseEvent;
import net.minecraftforge.event.entity.player.ArrowNockEvent;
import net.minecraftforge.event.entity.player.BonemealEvent;
import net.minecraftforge.event.entity.player.EntityInteractEvent;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.event.entity.player.PlayerDropsEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerOpenContainerEvent;
import net.minecraftforge.event.entity.player.PlayerPickupXpEvent;
import net.minecraftforge.event.entity.player.PlayerSleepInBedEvent;
import net.minecraftforge.event.entity.player.PlayerUseItemEvent;
import net.minecraftforge.event.entity.player.PlayerWakeUpEvent;
import net.minecraftforge.event.entity.player.UseHoeEvent;
import net.minecraftforge.event.world.BlockEvent;
import noppes.npcs.api.IWorld;
import noppes.npcs.api.entity.IPlayer;
import noppes.npcs.api.item.IItemCustomizable;
import noppes.npcs.api.item.IItemStack;
import noppes.npcs.config.ConfigMain;
import noppes.npcs.config.ConfigScript;
import noppes.npcs.constants.EnumQuestType;
import noppes.npcs.controllers.CustomEffectController;
import noppes.npcs.controllers.PartyController;
import noppes.npcs.controllers.PlayerDataController;
import noppes.npcs.controllers.ScriptController;
import noppes.npcs.controllers.data.Party;
import noppes.npcs.controllers.data.PlayerData;
import noppes.npcs.controllers.data.PlayerDataScript;
import noppes.npcs.controllers.data.PlayerQuestData;
import noppes.npcs.controllers.data.Quest;
import noppes.npcs.entity.EntityNPCInterface;
import noppes.npcs.items.ItemNpcTool;
import noppes.npcs.scripted.NpcAPI;
import noppes.npcs.scripted.item.ScriptCustomizableItem;

import static noppes.npcs.config.ConfigMain.TrackedQuestUpdateFrequency;

public class ScriptPlayerEventHandler {
    public ScriptPlayerEventHandler() {
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.PlayerTickEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.side == Side.SERVER && event.phase == TickEvent.Phase.START) {
            EntityPlayer player = event.player;

            if (player.ticksExisted % 10 == 0) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(player);
                IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(player);
                EventHooks.onPlayerTick(handler, scriptPlayer);

                for (int i = 0; i < player.inventory.getSizeInventory(); i++) {
                    ItemStack item = player.inventory.getStackInSlot(i);
                    if (item != null && NoppesUtilServer.isScriptableItem(item.getItem())) {
                        IItemCustomizable isw = (IItemCustomizable) NpcAPI.Instance().getIItemStack(item);
                        EventHooks.onScriptItemUpdate(isw, player);
                    }
                }

                if (ConfigMain.AttributesEnabled)
                    AttributeController.getTracker(player).updateIfChanged(player);
            }

            if (PlayerDataController.Instance != null) {
                PlayerData playerData = PlayerData.get(player);
                playerData.actionManager.tick();
                playerData.abilityData.tick(player);

                // Lock player movement during ability phases that require it
                // Skip zeroing if the ability has its own movement (Charge/Dash/Slam)
                if (playerData.abilityData.isMovementLocked()) {
                    Ability current = playerData.abilityData.getCurrentAbility();
                    if (current == null || !current.hasAbilityMovement()
                        || current.getPhase() != AbilityPhase.ACTIVE) {
                        boolean sFlying = playerData.abilityData.wasFlyingAtLock()
                            || AbilityController.Instance.isPlayerFlying(player);

                        player.motionX = 0;
                        if (!sFlying) {
                            player.motionY = Math.min(player.motionY, 0);
                        } else {
                            player.motionY = 0;
                        }
                        player.motionZ = 0;
                        player.velocityChanged = true;
                    }
                }

                // Zero WASD input during ability-controlled movement to prevent
                // moveEntityWithHeading from interfering with ability velocity
                {
                    Ability current = playerData.abilityData.getCurrentAbility();
                    if (current != null && current.hasAbilityMovement()
                        && current.getPhase() == AbilityPhase.ACTIVE) {
                        player.moveForward = 0;
                        player.moveStrafing = 0;
                    }
                }

                if (playerData.updateClient) {
                    PlayerDataSyncHandler.syncPlayerData((EntityPlayerMP) player, true);
                    playerData.updateClient = false;
                }

                if (playerData.timers.size() > 0) {
                    playerData.timers.update();
                }

                if (player.ticksExisted % 10 == 0) {
                    EntityPlayerMP mp = (EntityPlayerMP) player;
                    PlayerEffectSyncHelper.syncEffects(mp);
                    PlayerAbilitySyncHelper.syncAbilityCooldowns(mp);
                    PlayerAbilitySyncPacket.sendToPlayer(mp);
                    playerData.abilityData.ensureLockStateClear();
                }

                if (player.ticksExisted % 10 == 0)
                    CustomEffectController.Instance.runEffects(player);

                if (player.ticksExisted % 20 == 0)
                    CustomEffectController.Instance.decrementEffects(player);

                Party party = playerData.getPlayerParty();
                boolean trackingPartyQuest = playerData.questData.getTrackedQuest() != null && party != null && party.getQuest() != null && party.getQuest().getId() == playerData.questData.getTrackedQuest().getId();
                if (playerData.questData.getTrackedQuest() != null && !playerData.questData.activeQuests.containsKey(playerData.questData.getTrackedQuest().getId()) && !trackingPartyQuest) {
                    PlayerData.get(player).questData.untrackQuest();
                }

                if (player.ticksExisted % 20 == 0 && !PlayerData.get(player).skinOverlays.overlayList.isEmpty()) {
                    PlayerData.get(player).skinOverlays.updateClient();
                }

                if (TrackedQuestUpdateFrequency > 0 && player.ticksExisted % (TrackedQuestUpdateFrequency * 20) == 0) {
                    PlayerQuestData questData = playerData.questData;
                    if (questData != null) {
                        if (questData.getTrackedQuest() != null && ((Quest) questData.getTrackedQuest()).type == EnumQuestType.Item) {
                            if (trackingPartyQuest) {
                                NoppesUtilPlayer.sendPartyTrackedQuestData((EntityPlayerMP) event.player, party);
                            } else {
                                NoppesUtilPlayer.sendTrackedQuestData((EntityPlayerMP) event.player);
                            }
                        }
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public void invoke(EntityInteractEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (!event.entityPlayer.worldObj.isRemote && event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer ip = NoppesUtilServer.getIPlayer(event.entityPlayer);

            noppes.npcs.scripted.event.player.PlayerEvent.RightClickEvent rightClickEvent = new noppes.npcs.scripted.event.player.PlayerEvent.RightClickEvent(ip, 1, NpcAPI.Instance().getIEntity(event.target));
            boolean rightClick = EventHooks.onPlayerRightClick(handler, rightClickEvent);

            noppes.npcs.scripted.event.player.PlayerEvent.InteractEvent ev = new noppes.npcs.scripted.event.player.PlayerEvent.InteractEvent(ip, 1, NpcAPI.Instance().getIEntity(event.target));
            boolean interact = EventHooks.onPlayerInteract(handler, ev);

            event.setCanceled(rightClick || interact);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerInteractEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null || event.entityPlayer.worldObj.isRemote || !(event.entityPlayer instanceof EntityPlayerMP))
            return;

        if (event.action == PlayerInteractEvent.Action.LEFT_CLICK_BLOCK)
            return;

        IPlayer ip = NoppesUtilServer.getIPlayer(event.entityPlayer);
        PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
        PlayerData pd = PlayerData.get(event.entityPlayer);
        if (pd == null) {
            return;
        }

        if (event.action == PlayerInteractEvent.Action.RIGHT_CLICK_AIR) {
            // One press sends both clicks at once, so they arrive in one tick or on either side of its end.
            // A held button presses again only after four ticks
            int since = MinecraftServer.getServer().getTickCounter() - pd.blockClickTick;
            pd.airClickFollowsBlock = pd.hadInteract && since >= 0 && since <= 1;
            pd.hadInteract = false;
            if (pd.airClickFollowsBlock) {
                return;
            }
            noppes.npcs.scripted.event.player.PlayerEvent.RightClickEvent rightClickEvent = new noppes.npcs.scripted.event.player.PlayerEvent.RightClickEvent(ip, 0, null);
            event.setCanceled(EventHooks.onPlayerRightClick(handler, rightClickEvent));
        } else if (event.action == PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK) {
            pd.hadInteract = true;
            pd.blockClickTick = MinecraftServer.getServer().getTickCounter();
            IWorld iw = (IWorld) NpcAPI.Instance().getIWorld(event.world);
            Object blockCtx = NpcAPI.Instance().getIBlock(iw, event.x, event.y, event.z);
            noppes.npcs.scripted.event.player.PlayerEvent.RightClickEvent rightClickEvent = new noppes.npcs.scripted.event.player.PlayerEvent.RightClickEvent(ip, 2, blockCtx);
            event.setCanceled(EventHooks.onPlayerRightClick(handler, rightClickEvent));
        }
    }

    @SubscribeEvent
    public void invoke(ArrowNockEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (!event.entityPlayer.worldObj.isRemote && event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            noppes.npcs.scripted.event.player.PlayerEvent.RangedChargeEvent ev = new noppes.npcs.scripted.event.player.PlayerEvent.RangedChargeEvent(scriptPlayer);
            EventHooks.onPlayerBowCharge(handler, ev);
        }
    }

    @SubscribeEvent
    public void invoke(ArrowLooseEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (!event.entityPlayer.worldObj.isRemote && event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            noppes.npcs.scripted.event.player.PlayerEvent.RangedLaunchedEvent ev = new noppes.npcs.scripted.event.player.PlayerEvent.RangedLaunchedEvent(scriptPlayer, event.bow, event.charge);
            EventHooks.onPlayerRanged(handler, ev);
        }
    }

    @SubscribeEvent
    public void invoke(BlockEvent.BreakEvent event) {
        if (event.getPlayer() == null || event.getPlayer().worldObj == null)
            return;

        if (event.getPlayer().getHeldItem() != null && event.getPlayer().getHeldItem().getItem() instanceof ItemNpcTool) {
            event.setCanceled(true);
            return;
        }

        if (!event.getPlayer().worldObj.isRemote && event.world instanceof WorldServer && event.getPlayer() instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.getPlayer());
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.getPlayer());
            noppes.npcs.scripted.event.player.PlayerEvent.BreakEvent ev = new noppes.npcs.scripted.event.player.PlayerEvent.BreakEvent(scriptPlayer, NpcAPI.Instance().getIBlock(NpcAPI.Instance().getIWorld(event.world), NpcAPI.Instance().getIPos(event.x, event.y, event.z)), event.getExpToDrop());
            event.setCanceled(EventHooks.onPlayerBreak(handler, ev));
            event.setExpToDrop(ev.exp);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerUseItemEvent.Start event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            event.setCanceled(EventHooks.onStartUsingItem(handler, scriptPlayer, event.duration, event.item));
        }
    }

    @SubscribeEvent
    public void invoke(PlayerUseItemEvent.Tick event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            event.setCanceled(EventHooks.onUsingItem(handler, scriptPlayer, event.duration, event.item));
        }
    }

    @SubscribeEvent
    public void invoke(PlayerUseItemEvent.Stop event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            event.setCanceled(EventHooks.onStopUsingItem(handler, scriptPlayer, event.duration, event.item));
        }
    }

    @SubscribeEvent
    public void invoke(PlayerUseItemEvent.Finish event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onFinishUsingItem(handler, scriptPlayer, event.duration, event.item);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerDropsEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            event.setCanceled(EventHooks.onPlayerDropItems(handler, scriptPlayer, event.drops));
        }
    }

    @SubscribeEvent
    public void invoke(PlayerPickupXpEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerPickupXP(handler, scriptPlayer, event.orb);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.player.worldObj instanceof WorldServer && event.player instanceof EntityPlayerMP) {
            // A new entity has none of the gear's modifiers, and a saved one may be out of date.
            if (ConfigMain.AttributesEnabled)
                AttributeController.getTracker(event.player).recalcAttributes(event.player);

            // Fully reset ability state on dimension change (no cooldown rollover)
            PlayerData playerData = PlayerData.get(event.player);
            if (playerData != null) {
                playerData.abilityData.resetOnDimensionChange();
            }

            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            EventHooks.onPlayerChangeDim(handler, scriptPlayer, event.fromDim, event.toDim);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerEvent.ItemPickupEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (!event.player.worldObj.isRemote && !(event.player instanceof FakePlayer)) {
            PlayerData playerData = PlayerData.get(event.player);
            PlayerQuestData questData = playerData.questData;

            Party playerParty = playerData.getPlayerParty();
            if (playerParty != null) {
                PartyController.Instance().checkQuestCompletion(playerParty, EnumQuestType.Item);
            }

            questData.checkQuestCompletion(playerData, EnumQuestType.Item);
        }

        if (event.player.worldObj instanceof WorldServer && event.player instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            EventHooks.onPlayerPickUp(handler, scriptPlayer, event.pickedUp);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerOpenContainerEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && !(event.entityPlayer.openContainer instanceof ContainerPlayer) && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerContainerOpen(handler, scriptPlayer, event.entityPlayer.openContainer);
        }
    }

    @SubscribeEvent
    public void invoke(UseHoeEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerUseHoe(handler, scriptPlayer, event.current, event.x, event.y, event.z);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerSleepInBedEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerSleep(handler, scriptPlayer, event.x, event.y, event.z);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerWakeUpEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerWakeUp(handler, scriptPlayer, event.setSpawn);
        }
    }

    @SubscribeEvent
    public void invoke(FillBucketEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerFillBucket(handler, scriptPlayer, event.current, event.result);
        }
    }

    @SubscribeEvent
    public void invoke(BonemealEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerBonemeal(handler, scriptPlayer, event.x, event.y, event.z, event.world);
        }
    }

    @SubscribeEvent
    public void invoke(AchievementEvent event) {
        if (event.entityPlayer == null || event.entityPlayer.worldObj == null)
            return;

        if (event.entityPlayer.worldObj instanceof WorldServer && event.entityPlayer instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.entityPlayer);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityPlayer);
            EventHooks.onPlayerAchievement(handler, scriptPlayer, CustomNpcs.proxy.getAchievementDesc(event.achievement));
        }
    }

    @SubscribeEvent
    public void invoke(ItemTossEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.player.worldObj instanceof WorldServer && event.player instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            event.setCanceled(EventHooks.onPlayerToss(handler, scriptPlayer, event.entityItem));
        }
    }

    @SubscribeEvent
    public void invoke(LivingFallEvent event) {
        if (event.entityLiving == null || event.entityLiving.worldObj == null)
            return;

        if (event.entityLiving.worldObj instanceof WorldServer) {
            if (event.entityLiving instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entityLiving);
                IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityLiving);
                event.setCanceled(EventHooks.onPlayerFall(handler, scriptPlayer, event.distance));
            }
        }
    }

    @SubscribeEvent
    public void invoke(LivingEvent.LivingJumpEvent event) {
        if (event.entityLiving == null || event.entityLiving.worldObj == null)
            return;

        if (event.entityLiving.worldObj instanceof WorldServer) {
            if (event.entityLiving instanceof EntityPlayerMP) {
                // Cancel jump if movement is locked by an ability
                PlayerData playerData = PlayerData.get((EntityPlayer) event.entityLiving);
                if (playerData != null && playerData.abilityData.isMovementLocked()) {
                    event.entityLiving.motionY = 0;
                    event.entityLiving.velocityChanged = true;
                }

                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entityLiving);
                IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityLiving);
                EventHooks.onPlayerJump(handler, scriptPlayer);
            }
        }
    }

    @SubscribeEvent
    public void invoke(EntityStruckByLightningEvent event) {
        if (event.entity == null || event.entity.worldObj == null)
            return;

        if (event.entity.worldObj instanceof WorldServer) {
            if (event.entity instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entity);
                IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entity);
                EventHooks.onPlayerLightning(handler, scriptPlayer);
            }
        }
    }

    @SubscribeEvent
    public void invoke(PlaySoundAtEntityEvent event) {
        if (event.entity == null || event.entity.worldObj == null)
            return;

        if (event.entity.worldObj instanceof WorldServer) {
            if (event.entity instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entity);
                IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entity);
                EventHooks.onPlayerSound(handler, scriptPlayer, event.name, event.pitch, event.volume);
            }
        }
    }

    @SubscribeEvent
    public void invoke(LivingDeathEvent event) {
        if (event.entityLiving == null || event.entityLiving.worldObj == null)
            return;

        if (event.entityLiving.worldObj instanceof WorldServer) {
            Entity source = NoppesUtilServer.GetDamageSource(event.source);
            if (event.entityLiving instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entityLiving);
                try {
                    CustomEffectController.getInstance().killEffects((EntityPlayer) event.entityLiving);

                    IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.entityLiving);
                    EventHooks.onPlayerDeath(handler, scriptPlayer, event.source, source);
                } catch (Exception ignored) {
                }

                EntityPlayer player = (EntityPlayer) event.entityLiving;
                PlayerData playerData = PlayerData.get(player);
                // Cancel any executing ability on death
                playerData.abilityData.interruptCurrentAbility();
                if (ConfigScript.ClearActionsOnDeath)
                    playerData.actionManager.clear();
            }

            if (event.source.getEntity() instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.source.getEntity());
                IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.source.getEntity());
                EventHooks.onPlayerKills(handler, scriptPlayer, event.entityLiving);
            }

        }
    }

    @SubscribeEvent
    public void invoke(LivingAttackEvent event) {
        if (event.entityLiving == null || event.entityLiving.worldObj == null)
            return;

        if (event.entityLiving.worldObj instanceof WorldServer) {
            boolean cancel = event.isCanceled();
            Entity source = NoppesUtilServer.GetDamageSource(event.source);

            if (event.entityLiving instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entityLiving);
                noppes.npcs.scripted.event.player.PlayerEvent.AttackedEvent pevent = new noppes.npcs.scripted.event.player.PlayerEvent.AttackedEvent((IPlayer) NpcAPI.Instance().getIEntity((EntityPlayer) event.entityLiving), source, event.ammount, event.source);
                cancel = EventHooks.onPlayerAttacked(handler, pevent);
            }

            if (event.source.getEntity() instanceof EntityPlayerMP) {
                EntityPlayerMP playerMP = (EntityPlayerMP) event.source.getEntity();
                if (playerMP.getHeldItem() != null) {
                    IItemStack itemStack = NpcAPI.Instance().getIItemStack(playerMP.getHeldItem());
                    if (itemStack instanceof ScriptCustomizableItem) {
                        ScriptCustomizableItem sci = (ScriptCustomizableItem) itemStack;
                        int attackSpeed = sci.getAttackSpeed();
                        if (event.entityLiving.hurtResistantTime <= event.entityLiving.maxHurtResistantTime - attackSpeed) {
                            event.entityLiving.hurtResistantTime = 0;
                        }
                    }
                }

                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.source.getEntity());
                float attackAmount = event.ammount;
                AttributeAttackUtil.lastAttackCritted = null;
                if (ConfigMain.AttributesEnabled && !DBCAddon.IsAvailable()) {
                    EntityPlayer attackPlayer = (EntityPlayer) event.source.getEntity();
                    attackAmount = AttributeAttackUtil.calculateOutgoing(attackPlayer, attackAmount);
                    // For vanilla/modded mob targets, roll crit once and store for LivingHurtEvent
                    if (!(event.entityLiving instanceof EntityPlayerMP) && !(event.entityLiving instanceof EntityNPCInterface)) {
                        PlayerAttributeTracker tracker = AttributeController.getTracker(attackPlayer);
                        if (AttributeAttackUtil.rollCrit(tracker)) {
                            AttributeAttackUtil.lastAttackCritted = true;
                            attackAmount = AttributeAttackUtil.applyCritDamage(attackAmount, tracker);
                        } else {
                            AttributeAttackUtil.lastAttackCritted = false;
                        }
                    }
                }

                noppes.npcs.scripted.event.player.PlayerEvent.AttackEvent pevent1 = new noppes.npcs.scripted.event.player.PlayerEvent.AttackEvent((IPlayer) NpcAPI.Instance().getIEntity((EntityPlayer) event.source.getEntity()), event.entityLiving, attackAmount, event.source);
                cancel = cancel || EventHooks.onPlayerAttack(handler, pevent1);
            }

            // Dodge & Counter: cancel attack entirely
            if (!cancel && event.entityLiving instanceof EntityPlayerMP) {
                PlayerData pData = PlayerData.get((EntityPlayer) event.entityLiving);
                if (pData != null && pData.abilityData != null) {
                    AbilityDefend defend = pData.abilityData.getActiveDefend();
                    if (defend instanceof AbilityDodge || defend instanceof AbilityCounter) {
                        EntityLivingBase attacker = source instanceof EntityLivingBase ? (EntityLivingBase) source : null;
                        float result = defend.onDefend(attacker, event.source, event.ammount);
                        if (result != event.ammount) {
                            cancel = true;
                        }
                    }
                }
            }

            event.setCanceled(cancel);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void invoke(LivingHurtEvent event) {
        if (event.entityLiving == null || event.entityLiving.worldObj == null)
            return;

        if (event.entityLiving.worldObj instanceof WorldServer) {
            boolean cancel = event.isCanceled();
            Entity source = NoppesUtilServer.GetDamageSource(event.source);
            // Player to Player Interaction
            if (ConfigMain.AttributesEnabled && !DBCAddon.IsAvailable()) {
                if (event.entityLiving instanceof EntityPlayerMP && source instanceof EntityPlayerMP) {
                    event.ammount = AttributeAttackUtil.calculateDamagePlayerToPlayer((EntityPlayer) source, (EntityPlayer) event.entityLiving, event.ammount);
                } else if (!(event.entityLiving instanceof EntityNPCInterface) && source instanceof EntityPlayer) {
                    event.ammount = AttributeAttackUtil.calculateOutgoing((EntityPlayer) source, event.ammount);
                    if (AttributeAttackUtil.lastAttackCritted != null) {
                        // Use the crit decision from LivingAttackEvent
                        if (AttributeAttackUtil.lastAttackCritted)
                            event.ammount = AttributeAttackUtil.applyCritDamage(event.ammount, AttributeController.getTracker((EntityPlayer) source));
                        AttributeAttackUtil.lastAttackCritted = null;
                    } else {
                        // Fallback: roll independently (no preceding LivingAttackEvent)
                        event.ammount = AttributeAttackUtil.applyCrit(event.ammount, AttributeController.getTracker((EntityPlayer) source));
                    }
                }
            }

            if (event.entityLiving instanceof EntityPlayerMP) {
                // Handle ability damage interactions
                PlayerData pData = PlayerData.get((EntityPlayer) event.entityLiving);
                if (pData != null && pData.abilityData != null && pData.abilityData.isExecutingAbility()) {
                    if (pData.abilityData.isCurrentAbilityInvulnerable()) {
                        event.ammount = 0;
                        cancel = true;
                    } else {
                        // Guard: reduce damage
                        AbilityDefend defend = pData.abilityData.getActiveDefend();
                        if (defend instanceof AbilityGuard) {
                            EntityLivingBase attacker = source instanceof EntityLivingBase ? (EntityLivingBase) source : null;
                            event.ammount = defend.onDefend(attacker, event.source, event.ammount);
                        }

                        float modified = pData.abilityData.onDamage(event.source, event.ammount);
                        event.ammount = modified;
                    }
                }

                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) event.entityLiving);
                noppes.npcs.scripted.event.player.PlayerEvent.DamagedEvent pevent = new noppes.npcs.scripted.event.player.PlayerEvent.DamagedEvent((IPlayer) NpcAPI.Instance().getIEntity((EntityPlayer) event.entityLiving), source, event.ammount, event.source);
                cancel = cancel || EventHooks.onPlayerDamaged(handler, pevent);
                event.ammount = pevent.damage;
            }

            if (source instanceof EntityPlayerMP) {
                PlayerDataScript handler = ScriptController.Instance.getPlayerScripts((EntityPlayer) source);
                noppes.npcs.scripted.event.player.PlayerEvent.DamagedEntityEvent pevent1 = new noppes.npcs.scripted.event.player.PlayerEvent.DamagedEntityEvent((IPlayer) NpcAPI.Instance().getIEntity(source), event.entityLiving, event.ammount, event.source);
                cancel = cancel || EventHooks.onPlayerDamagedEntity(handler, pevent1);
                event.ammount = pevent1.damage;
            }

            event.setCanceled(cancel);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerEvent.PlayerRespawnEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.player.worldObj instanceof WorldServer && event.player instanceof EntityPlayerMP) {
            // A new entity has none of the gear's modifiers, and a saved one may be out of date.
            if (ConfigMain.AttributesEnabled)
                AttributeController.getTracker(event.player).recalcAttributes(event.player);

            // Reset ability state for reconstructed entity and re-sync to client.
            // The death handler already interrupted the ability (with events/cooldowns),
            // so this just cleans up transient state and syncs the new entity.
            PlayerData playerData = PlayerData.get(event.player);
            if (playerData != null) {
                playerData.abilityData.resetOnRespawn();
            }

            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            EventHooks.onPlayerRespawn(handler, scriptPlayer);
        }
    }

    @SubscribeEvent
    public void invoke(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.player.worldObj instanceof WorldServer && event.player instanceof EntityPlayerMP) {
            // A new entity has none of the gear's modifiers, and a saved one may be out of date.
            if (ConfigMain.AttributesEnabled)
                AttributeController.getTracker(event.player).recalcAttributes(event.player);

            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            EventHooks.onPlayerLogin(handler, scriptPlayer);

            PlayerData playerData = PlayerData.get(event.player);
            Quest quest = (Quest) playerData.questData.getTrackedQuest();
            if (quest != null) {
                Party party = playerData.getPlayerParty();
                if (party != null && party.getQuest() != null && party.getQuest().getId() == quest.getId()) {
                    NoppesUtilPlayer.sendPartyTrackedQuestData((EntityPlayerMP) event.player, party);
                } else {
                    NoppesUtilPlayer.sendTrackedQuestData((EntityPlayerMP) event.player);
                }
            }

            PlayerData.get(event.player).skinOverlays.updateClient();
        }
    }

    @SubscribeEvent
    public void invoke(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.player.worldObj instanceof WorldServer && event.player instanceof EntityPlayerMP) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            AttributeController.removeTracker(event.player.getUniqueID());
            EventHooks.onPlayerLogout(handler, scriptPlayer);
        }
    }

    @SubscribeEvent(
        priority = EventPriority.HIGHEST
    )
    public void invoke(net.minecraftforge.event.ServerChatEvent event) {
        if (event.player == null || event.player.worldObj == null)
            return;

        if (event.player.worldObj instanceof WorldServer && !event.player.equals(EntityNPCInterface.chateventPlayer)) {
            PlayerDataScript handler = ScriptController.Instance.getPlayerScripts(event.player);
            IPlayer scriptPlayer = (IPlayer) NpcAPI.Instance().getIEntity(event.player);
            String message = event.message;
            noppes.npcs.scripted.event.player.PlayerEvent.ChatEvent ev = new noppes.npcs.scripted.event.player.PlayerEvent.ChatEvent(scriptPlayer, event.message);
            EventHooks.onPlayerChat(handler, ev);
            event.setCanceled(ev.isCanceled());
            if (!message.equals(ev.message)) {
                ChatComponentTranslation chat = new ChatComponentTranslation("", new Object[0]);
                chat.appendSibling(ForgeHooks.newChatWithLinks(ev.message));
                event.component = chat;
            }
        }
    }
}
