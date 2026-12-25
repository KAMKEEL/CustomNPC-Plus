package noppes.npcs.controllers;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import noppes.npcs.CustomNpcs;
import noppes.npcs.CustomNpcsPermissions;
import noppes.npcs.EventHooks;
import noppes.npcs.LogWriter;
import noppes.npcs.api.entity.IPlayer;
import noppes.npcs.api.handler.IAuctionHandler;
import noppes.npcs.api.handler.data.IAuctionListing;
import noppes.npcs.api.item.IItemStack;
import noppes.npcs.config.ConfigMarket;
import noppes.npcs.constants.EnumAuctionLogAction;
import noppes.npcs.constants.EnumAuctionSort;
import noppes.npcs.constants.EnumAuctionStatus;
import noppes.npcs.constants.EnumClaimType;
import noppes.npcs.constants.EnumNotificationType;
import noppes.npcs.controllers.data.AuctionBlacklist;
import noppes.npcs.controllers.data.AuctionClaim;
import noppes.npcs.controllers.data.AuctionFilter;
import noppes.npcs.controllers.data.AuctionListing;
import noppes.npcs.controllers.data.PlayerData;
import noppes.npcs.controllers.data.PlayerDataScript;
import noppes.npcs.controllers.data.PlayerTradeData;
import noppes.npcs.scripted.NpcAPI;
import noppes.npcs.scripted.event.player.AuctionEvent;
import noppes.npcs.util.CustomNPCsThreader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Main controller for the Auction system.
 * <p>
 * Thread Safety:
 * - Uses ConcurrentHashMap for all data stores - no locking required
 * - Claims are stored in PlayerData, not here - reduces contention
 * - Saves are performed asynchronously on the CNPC+ thread
 * <p>
 * Performance:
 * - Auction processing runs every 30 seconds (600 ticks)
 * - Save interval is every 30 seconds (600 ticks)
 * - Player-specific queries use indexed maps for fast lookups
 */
public class AuctionController implements IAuctionHandler {
    public static AuctionController Instance;

    // Main data stores - listings only, claims are stored in PlayerData
    private final Map<String, AuctionListing> listings = new ConcurrentHashMap<>();
    // Shared global claims for admin-managed auction actions
    private final List<AuctionClaim> globalClaims = new CopyOnWriteArrayList<>();

    // =========================================
    // Player Indices for O(1) Lookups
    // =========================================

    /**
     * Listings by seller UUID - for quick "my listings" lookups
     */
    private final Map<UUID, Set<String>> playerListingIds = new ConcurrentHashMap<>();

    /**
     * Listings where player is current high bidder
     */
    private final Map<UUID, Set<String>> playerBidIds = new ConcurrentHashMap<>();

    /**
     * Cached max trade slots per player - computed on login, cleared on logout
     */
    private final Map<UUID, Integer> playerMaxTradesCache = new ConcurrentHashMap<>();

    // =========================================
    // Threading & State
    // =========================================

    /**
     * Flag indicating data needs to be saved
     */
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    /**
     * Flag to prevent concurrent saves
     */
    private final AtomicBoolean saving = new AtomicBoolean(false);

    private String filePath = "";
    private int tickCounter = 0;

    /**
     * Process auctions and save every 30 seconds (600 ticks)
     */
    private static final int TICK_INTERVAL = 600;

    public AuctionController() {
        Instance = this;
        AuctionBlacklist.reload();
        load();
    }

    public static AuctionController getInstance() {
        if (Instance == null || needsNewInstance()) {
            Instance = new AuctionController();
        }
        return Instance;
    }

    private static boolean needsNewInstance() {
        if (Instance == null) return true;
        File file = CustomNpcs.getWorldSaveDirectory();
        if (file == null) return false;
        return !Instance.filePath.equals(file.getAbsolutePath());
    }

    // =========================================
    // Tick Processing
    // =========================================

    public void onServerTick() {
        if (!ConfigMarket.AuctionEnabled) return;

        tickCounter++;

        // Process auctions and save every 30 seconds
        if (tickCounter >= TICK_INTERVAL) {
            tickCounter = 0;
            processEndedAuctions();
            if (dirty.get()) {
                saveAsync();
            }
        }
    }

    private void processEndedAuctions() {
        boolean changed = false;
        for (AuctionListing listing : listings.values()) {
            if (listing.status == EnumAuctionStatus.ACTIVE && listing.isExpired()) {
                endAuction(listing);
                changed = true;
            }
        }
        if (changed) {
            markDirty();
        }
    }

    private void endAuction(AuctionListing listing) {
        synchronized (listing) {
            if (listing.status != EnumAuctionStatus.ACTIVE) return;

            listing.status = EnumAuctionStatus.ENDED;
            boolean isGlobalListing = listing.isGlobalListing;

            // Remove from seller's active listings
            if (!isGlobalListing && listing.sellerUUID != null) {
                removeFromPlayerListings(listing.sellerUUID, listing.id);
            }

            // Remove from bidder's active bids if any
            if (listing.highBidderUUID != null) {
                removeFromPlayerBids(listing.highBidderUUID, listing.id);
            }

            // Get item display name safely
            String itemDisplayName = listing.item != null ? listing.item.getDisplayName() : "Unknown Item";

            if (listing.hasBids()) {
                // Auction sold - create claims
                AuctionClaim itemClaim = AuctionClaim.createItemWonClaim(
                    listing.highBidderUUID, listing.highBidderName, listing.id, listing.item);
                addClaimToPlayer(listing.highBidderUUID, itemClaim);

                long saleAmount = listing.currentBid;
                long tax = (long) (saleAmount * ConfigMarket.SalesTaxPercent);
                long sellerReceives = saleAmount - tax;

                AuctionClaim currencyClaim = AuctionClaim.createCurrencyClaim(
                    listing.sellerUUID, listing.sellerName, listing.id, sellerReceives,
                    itemDisplayName, listing.highBidderName);
                if (isGlobalListing) {
                    addGlobalClaim(currencyClaim);
                } else {
                    addClaimToPlayer(listing.sellerUUID, currencyClaim);
                }

                // Notifications
                sendNotificationToPlayer(listing.highBidderUUID, EnumNotificationType.AUCTION_WON, listing.id,
                    "You won the auction for " + itemDisplayName + "!");
                if (!isGlobalListing && listing.sellerUUID != null) {
                    sendNotificationToPlayer(listing.sellerUUID, EnumNotificationType.AUCTION_SOLD, listing.id,
                        "Your " + itemDisplayName + " sold for " + saleAmount + " " + ConfigMarket.CurrencyName + "!");
                }

                logAuction(EnumAuctionLogAction.SOLD, listing.sellerName, itemDisplayName, saleAmount,
                    "Winner: " + listing.highBidderName + ", Tax: " + tax + (isGlobalListing ? ", Global listing" : ""));
            } else {
                // No bids - return item to seller/global claims
                AuctionClaim returnClaim = AuctionClaim.createItemReturnedClaim(
                    listing.sellerUUID, listing.sellerName, listing.id, listing.item);
                if (isGlobalListing) {
                    addGlobalClaim(returnClaim);
                } else {
                    addClaimToPlayer(listing.sellerUUID, returnClaim);
                    if (listing.sellerUUID != null) {
                        sendNotificationToPlayer(listing.sellerUUID, EnumNotificationType.AUCTION_EXPIRED, listing.id,
                            "Your auction for " + itemDisplayName + " expired with no bids.");
                    }
                }

                logAuction(EnumAuctionLogAction.EXPIRED, listing.sellerName, itemDisplayName, listing.startingPrice,
                    "No bids" + (isGlobalListing ? ", Global listing" : ""));
            }
        }
    }

    // =========================================
    // Index Management
    // =========================================

    private void addToPlayerListings(UUID playerUUID, String listingId) {
        if (playerUUID == null || listingId == null || listingId.isEmpty()) return;
        playerListingIds.computeIfAbsent(playerUUID, k -> ConcurrentHashMap.newKeySet()).add(listingId);
    }

    private void removeFromPlayerListings(UUID playerUUID, String listingId) {
        if (playerUUID == null || listingId == null || listingId.isEmpty()) return;
        Set<String> ids = playerListingIds.get(playerUUID);
        if (ids != null) {
            ids.remove(listingId);
            if (ids.isEmpty()) {
                playerListingIds.remove(playerUUID);
            }
        }
    }

    private void addToPlayerBids(UUID playerUUID, String listingId) {
        if (playerUUID == null || listingId == null || listingId.isEmpty()) return;
        playerBidIds.computeIfAbsent(playerUUID, k -> ConcurrentHashMap.newKeySet()).add(listingId);
    }

    private void removeFromPlayerBids(UUID playerUUID, String listingId) {
        if (playerUUID == null || listingId == null || listingId.isEmpty()) return;
        Set<String> ids = playerBidIds.get(playerUUID);
        if (ids != null) {
            ids.remove(listingId);
            if (ids.isEmpty()) {
                playerBidIds.remove(playerUUID);
            }
        }
    }

    /**
     * Add a claim to a player's trade data.
     * If player is online, adds directly. If offline, loads their data file and updates it.
     */
    private void addClaimToPlayer(UUID playerUUID, AuctionClaim claim) {
        if (playerUUID == null || claim == null) return;

        PlayerData data = PlayerDataController.Instance.getData(playerUUID);
        if (data != null) {
            data.tradeData.addClaim(claim);
            data.updateClient = true;
            data.save();
        }
    }

    /**
     * Add a claim to the global admin claims pool.
     */
    private void addGlobalClaim(AuctionClaim claim) {
        if (claim == null || claim.claimed) return;

        // Global claims are not tied to a single player.
        claim.playerUUID = null;
        claim.playerName = "Global";
        synchronized (globalClaims) {
            // Prevent duplicate claim IDs
            for (AuctionClaim existing : globalClaims) {
                if (existing.id.equals(claim.id)) {
                    return;
                }
            }
            globalClaims.add(claim);
        }
        markDirty();
    }

    private List<AuctionClaim> getGlobalClaimsSnapshot() {
        List<AuctionClaim> result = new ArrayList<>();
        for (AuctionClaim claim : globalClaims) {
            if (claim != null && !claim.claimed) {
                result.add(claim);
            }
        }
        return result;
    }

    private AuctionClaim getGlobalClaimInternal(String claimId) {
        if (claimId == null || claimId.isEmpty()) return null;
        synchronized (globalClaims) {
            for (AuctionClaim claim : globalClaims) {
                if (claim != null && !claim.claimed && claimId.equals(claim.id)) {
                    return claim;
                }
            }
        }
        return null;
    }

    private boolean claimAndRemoveGlobal(String claimId) {
        synchronized (globalClaims) {
            AuctionClaim claim = getGlobalClaimInternal(claimId);
            if (claim == null) return false;
            claim.claimed = true;
            return globalClaims.remove(claim);
        }
    }

    /**
     * Full list of unclaimed global claims sorted newest-first.
     */
    public List<AuctionClaim> getAllGlobalClaims() {
        List<AuctionClaim> snapshot = getGlobalClaimsSnapshot();
        snapshot.sort((a, b) -> Long.compare(b.createdTime, a.createdTime));
        return snapshot;
    }

    /**
     * Full list of active global listings sorted newest-first.
     */
    public List<AuctionListing> getActiveGlobalListings() {
        List<AuctionListing> result = new ArrayList<>();
        for (AuctionListing listing : listings.values()) {
            if (listing == null) continue;
            if (!listing.isGlobalListing) continue;
            if (!listing.isActive()) continue;
            result.add(listing);
        }
        result.sort((a, b) -> Long.compare(b.createdTime, a.createdTime));
        return result;
    }

    // =========================================
    // Listing Management
    // =========================================

    public String createListing(EntityPlayer player, ItemStack item, long startingPrice, long buyoutPrice) {
        if (!ConfigMarket.AuctionEnabled) {
            return "Auction is disabled.";
        }

        // Check blacklist (with bypass for admins)
        if (AuctionBlacklist.isBlacklistedForPlayer(item, player)) {
            return "This item cannot be listed on the Auction House.";
        }

        // Validate prices
        if (startingPrice <= 0) {
            return "Starting price must be positive.";
        }
        if (startingPrice < ConfigMarket.MinimumListingPrice) {
            return "Starting price must be at least " + ConfigMarket.MinimumListingPrice + " " + ConfigMarket.CurrencyName + ".";
        }
        if (startingPrice > ConfigMarket.MaxBalance) {
            return "Starting price exceeds maximum allowed value.";
        }

        // Validate buyout price if set
        if (buyoutPrice < 0) {
            return "Buyout price cannot be negative.";
        }
        if (buyoutPrice > 0 && buyoutPrice < startingPrice) {
            return "Buyout price must be higher than starting price.";
        }
        if (buyoutPrice > ConfigMarket.MaxBalance) {
            return "Buyout price exceeds maximum allowed value.";
        }

        UUID playerUUID = player.getUniqueID();
        String playerName = player.getCommandSenderName();

        // Check trade slot limit (listings + bids + claims)
        int currentTrades = getPlayerTradeSlotCount(player);
        int maxTrades = getMaxTradesForPlayer(player);
        if (currentTrades >= maxTrades) {
            return "You have reached your maximum trade slots (" + maxTrades + ").";
        }

        // Check listing fee
        PlayerData playerData = PlayerData.get(player);
        if (playerData == null) {
            return "Could not access player data.";
        }

        PlayerTradeData currency = playerData.tradeData;
        long fee = ConfigMarket.ListingFee;
        if (fee > 0 && !currency.canAfford(fee)) {
            return "You cannot afford the listing fee (" + fee + " " + ConfigMarket.CurrencyName + ").";
        }

        // Fire auction create event (cancelable)
        PlayerDataScript createHandler = ScriptController.Instance.getPlayerScripts(player);
        IPlayer iCreator = (IPlayer) NpcAPI.Instance().getIEntity(player);
        AuctionEvent.CreateEvent createEvent = new AuctionEvent.CreateEvent(
            iCreator, NpcAPI.Instance().getIItemStack(item), startingPrice, buyoutPrice);
        if (EventHooks.onAuctionCreate(createHandler, createEvent)) {
            return "Auction creation was cancelled.";
        }

        // Deduct fee
        if (fee > 0 && !currency.withdraw(fee)) {
            return "Failed to deduct listing fee.";
        }

        // Calculate duration
        long durationMs = ConfigMarket.AuctionDurationHours * 60L * 60L * 1000L;

        // Create listing
        AuctionListing listing = new AuctionListing(playerUUID, playerName, item, startingPrice, buyoutPrice, durationMs);
        listings.put(listing.id, listing);
        addToPlayerListings(playerUUID, listing.id);

        markDirty();

        logAuction(EnumAuctionLogAction.CREATED, playerName, item.getDisplayName(), startingPrice,
            "Buyout: " + (buyoutPrice > 0 ? buyoutPrice : "None") + ", Fee: " + fee);

        return null; // Success
    }

    /**
     * Create a fake/global listing managed through the global auction admin GUI.
     * Global listings do not consume player currency and route proceeds to global claims.
     */
    public String createGlobalListing(EntityPlayer admin, String sellerName, ItemStack item, long startingPrice, long buyoutPrice, int durationHours) {
        if (!ConfigMarket.AuctionEnabled) {
            return "Auction is disabled.";
        }
        if (admin == null) {
            return "Admin is missing.";
        }
        if (item == null) {
            return "No item provided.";
        }

        // Validate prices
        if (startingPrice <= 0) {
            return "Starting price must be positive.";
        }
        if (startingPrice < ConfigMarket.MinimumListingPrice) {
            return "Starting price must be at least " + ConfigMarket.MinimumListingPrice + " " + ConfigMarket.CurrencyName + ".";
        }
        if (buyoutPrice < 0) {
            return "Buyout price cannot be negative.";
        }
        if (buyoutPrice > 0 && buyoutPrice < startingPrice) {
            return "Buyout price must be higher than starting price.";
        }

        String cleanSeller = sellerName != null ? sellerName.trim() : "";
        if (cleanSeller.isEmpty()) {
            cleanSeller = "Server";
        }

        int hours = durationHours > 0 ? durationHours : ConfigMarket.AuctionDurationHours;
        long durationMs = hours * 60L * 60L * 1000L;

        // Global listings do not belong to a player UUID, only to the global pool.
        AuctionListing listing = new AuctionListing(null, cleanSeller, item, startingPrice, buyoutPrice, durationMs);
        listing.isGlobalListing = true;
        listings.put(listing.id, listing);
        markDirty();

        logAuction(EnumAuctionLogAction.CREATED, admin.getCommandSenderName(), item.getDisplayName(), startingPrice,
            "Global listing, Seller: " + cleanSeller + ", Buyout: " + (buyoutPrice > 0 ? buyoutPrice : "None") + ", DurationHours: " + hours);
        return null;
    }

    public String cancelListing(String listingId, EntityPlayer player, boolean isAdmin) {
        AuctionListing listing = listings.get(listingId);
        if (listing == null) {
            return "Listing not found.";
        }

        if (isAdmin && listing.isGlobalListing) {
            return adminStopListingToGlobal(listingId, player, true);
        }

        synchronized (listing) {
            if (!listing.status.canCancel()) {
                return "This auction cannot be cancelled.";
            }

            UUID playerUUID = player.getUniqueID();
            if (!isAdmin && !listing.isSeller(playerUUID)) {
                return "You can only cancel your own listings.";
            }

            // Fire auction cancel event (cancelable)
            PlayerDataScript cancelHandler = ScriptController.Instance.getPlayerScripts(player);
            IPlayer iCanceller = (IPlayer) NpcAPI.Instance().getIEntity(player);
            AuctionEvent.CancelEvent cancelEvent = new AuctionEvent.CancelEvent(iCanceller, listing, isAdmin);
            if (EventHooks.onAuctionCancel(cancelHandler, cancelEvent)) {
                return "Auction cancellation was prevented.";
            }

            // The script may have cancelled or bought it itself
            if (!listing.status.canCancel()) {
                return "This auction cannot be cancelled.";
            }

            // Handle penalty if there are bids
            if (listing.hasBids()) {
                long penalty = (long) (listing.currentBid * ConfigMarket.CancellationPenaltyPercent);

                // Refund bidder (no item - can't rebid on cancelled auction)
                AuctionClaim refundClaim = AuctionClaim.createRefundClaim(
                    listing.highBidderUUID, listing.highBidderName, listing.id, listing.currentBid,
                    listing.item.getDisplayName(), listing.sellerName, null);
                addClaimToPlayer(listing.highBidderUUID, refundClaim);

                // Remove from bidder's active bids
                removeFromPlayerBids(listing.highBidderUUID, listing.id);

                sendNotificationToPlayer(listing.highBidderUUID, EnumNotificationType.AUCTION_OUTBID, listing.id,
                    "The auction for " + listing.item.getDisplayName() + " was cancelled. Your bid has been refunded.");

                // Return item to seller
                AuctionClaim itemClaim = AuctionClaim.createItemReturnedClaim(
                    listing.sellerUUID, listing.sellerName, listing.id, listing.item);
                addClaimToPlayer(listing.sellerUUID, itemClaim);

                // Deduct cancellation penalty from seller
                if (penalty > 0) {
                    // A failed charge must not stop the cancel: the refund and item claims are already filed
                    try {
                        PlayerData sellerData = PlayerDataController.Instance.getData(listing.sellerUUID);
                        if (sellerData != null) {
                            if (!sellerData.tradeData.withdraw(penalty)) {
                                // Withdraw whatever they have if they can't cover the full penalty
                                long available = sellerData.tradeData.getBalance();
                                if (available > 0) {
                                    sellerData.tradeData.withdraw(available);
                                }
                            }
                            sellerData.save();
                        }
                    } catch (Exception e) {
                        LogWriter.error("Could not charge the auction cancel penalty to " + listing.sellerName, e);
                    }
                }

                logAuction(EnumAuctionLogAction.CANCELLED, listing.sellerName, listing.item.getDisplayName(), listing.currentBid,
                    "Penalty: " + penalty + ", Bidder refunded: " + listing.highBidderName +
                        (isAdmin ? ", Cancelled by admin: " + player.getCommandSenderName() : ""));
            } else {
                // No bids - just return item
                AuctionClaim itemClaim = AuctionClaim.createItemReturnedClaim(
                    listing.sellerUUID, listing.sellerName, listing.id, listing.item);
                addClaimToPlayer(listing.sellerUUID, itemClaim);

                logAuction(EnumAuctionLogAction.CANCELLED, listing.sellerName, listing.item.getDisplayName(), listing.startingPrice,
                    "No bids" + (isAdmin ? ", Cancelled by admin: " + player.getCommandSenderName() : ""));
            }

            // Remove from seller's active listings
            removeFromPlayerListings(listing.sellerUUID, listing.id);

            listing.status = EnumAuctionStatus.CANCELLED;
            markDirty();
        }

        return null; // Success
    }

    // =========================================
    // Bidding
    // =========================================

    public String placeBid(String listingId, EntityPlayer player, long bidAmount) {
        if (!ConfigMarket.AuctionEnabled) {
            return "Auction is disabled.";
        }

        // Validate bid amount
        if (bidAmount <= 0) {
            return "Bid amount must be positive.";
        }

        UUID playerUUID = player.getUniqueID();
        String playerName = player.getCommandSenderName();

        AuctionListing listing = listings.get(listingId);
        if (listing == null) {
            return "Listing not found.";
        }

        synchronized (listing) {
            // Check status and expiry
            if (!listing.status.canBid()) {
                return "This auction has ended.";
            }

            if (listing.isExpired()) {
                return "This auction has ended.";
            }

            // CRITICAL: Prevent bidding on own items
            if (listing.isSeller(playerUUID)) {
                return "You cannot bid on your own auction.";
            }

            // Prevent rebidding if already highest bidder
            if (listing.isHighBidder(playerUUID)) {
                return "You are already the highest bidder. Use buyout if you want to purchase immediately.";
            }

            // Check minimum bid
            long minBid = listing.getMinimumBid(ConfigMarket.MinBidIncrementPercent);
            if (bidAmount < minBid) {
                return "Bid must be at least " + minBid + " " + ConfigMarket.CurrencyName + ".";
            }

            // Prevent bidding at or above buyout price
            if (listing.hasBuyout() && bidAmount >= listing.buyoutPrice) {
                return "Your bid meets or exceeds the buyout price. Use Buy Now instead.";
            }

            // Check currency
            PlayerData playerData = PlayerData.get(player);
            if (playerData == null) {
                return "Could not access player data.";
            }

            PlayerTradeData currency = playerData.tradeData;

            // Full bid amount charged since we don't allow rebidding
            long amountToCharge = bidAmount;

            if (!currency.canAfford(amountToCharge)) {
                return "You cannot afford this bid.";
            }

            // Fire auction bid event (cancelable)
            PlayerDataScript bidHandler = ScriptController.Instance.getPlayerScripts(player);
            IPlayer iBidder = (IPlayer) NpcAPI.Instance().getIEntity(player);
            AuctionEvent.BidEvent bidEvent = new AuctionEvent.BidEvent(iBidder, listing, bidAmount);
            if (EventHooks.onAuctionBid(bidHandler, bidEvent)) {
                return "Bid was cancelled.";
            }

            // The script may have ended the listing, or bid on it itself
            if (!listing.status.canBid()) {
                return "This auction has ended.";
            }
            if (listing.isHighBidder(playerUUID)) {
                return "You are already the highest bidder. Use buyout if you want to purchase immediately.";
            }
            minBid = listing.getMinimumBid(ConfigMarket.MinBidIncrementPercent);
            if (bidAmount < minBid) {
                return "Bid must be at least " + minBid + " " + ConfigMarket.CurrencyName + ".";
            }

            // Store previous bidder info
            UUID previousBidder = listing.highBidderUUID;
            long previousBid = listing.currentBid;

            // Deduct bid from new bidder FIRST
            if (!currency.withdraw(amountToCharge)) {
                return "Failed to deduct bid amount.";
            }

            // Refund previous bidder (include item for rebid option)
            if (listing.hasBids() && previousBidder != null) {
                AuctionClaim refundClaim = AuctionClaim.createRefundClaim(
                    previousBidder, listing.highBidderName, listing.id, previousBid,
                    listing.item.getDisplayName(), playerName, listing.item);
                addClaimToPlayer(previousBidder, refundClaim);

                // Remove from previous bidder's active bids
                removeFromPlayerBids(previousBidder, listing.id);

                sendNotificationToPlayer(previousBidder, EnumNotificationType.AUCTION_OUTBID, listing.id,
                    "You were outbid on " + listing.item.getDisplayName() + "!");
            }

            // Update listing
            listing.highBidderUUID = playerUUID;
            listing.highBidderName = playerName;
            listing.currentBid = bidAmount;
            listing.bidCount++;

            // Add to new bidder's active bids
            addToPlayerBids(playerUUID, listing.id);

            // Snipe protection (must be inside sync to prevent race with endAuction)
            listing.extendForSnipeProtection(ConfigMarket.SnipeProtectionMinutes);
        }

        markDirty();

        logAuction(EnumAuctionLogAction.BID, playerName, listing.item.getDisplayName(), bidAmount,
            "Bids: " + listing.bidCount + ", Seller: " + listing.sellerName);

        return null; // Success
    }

    public String buyout(String listingId, EntityPlayer player) {
        if (!ConfigMarket.AuctionEnabled) {
            return "Auction is disabled.";
        }

        UUID playerUUID = player.getUniqueID();
        String playerName = player.getCommandSenderName();

        AuctionListing listing = listings.get(listingId);
        if (listing == null) {
            return "Listing not found.";
        }

        synchronized (listing) {
            // Check status and expiry
            if (!listing.status.canBid()) {
                return "This auction has ended.";
            }

            if (listing.isExpired()) {
                return "This auction has ended.";
            }

            if (!listing.hasBuyout()) {
                return "This auction does not have a buyout price.";
            }

            // CRITICAL: Prevent buying own items
            if (listing.isSeller(playerUUID)) {
                return "You cannot buy your own auction.";
            }

            // Check currency
            PlayerData playerData = PlayerData.get(player);
            if (playerData == null) {
                return "Could not access player data.";
            }

            PlayerTradeData currency = playerData.tradeData;

            // If buyer is already the high bidder, only charge the difference
            boolean isCurrentBidder = listing.isHighBidder(playerUUID);
            long amountToCharge = isCurrentBidder
                ? (listing.buyoutPrice - listing.currentBid)
                : listing.buyoutPrice;

            if (!currency.canAfford(amountToCharge)) {
                if (isCurrentBidder) {
                    return "You cannot afford the remaining " + amountToCharge + " " + ConfigMarket.CurrencyName + " for buyout.";
                }
                return "You cannot afford the buyout price.";
            }

            // Fire auction buyout event (cancelable)
            PlayerDataScript buyoutHandler = ScriptController.Instance.getPlayerScripts(player);
            IPlayer iBuyer = (IPlayer) NpcAPI.Instance().getIEntity(player);
            AuctionEvent.BuyoutEvent buyoutEvent = new AuctionEvent.BuyoutEvent(iBuyer, listing);
            if (EventHooks.onAuctionBuyout(buyoutHandler, buyoutEvent)) {
                return "Buyout was cancelled.";
            }

            // The script may have ended the listing, or changed whose bid is held against the price
            if (!listing.status.canBid()) {
                return "This auction has ended.";
            }
            isCurrentBidder = listing.isHighBidder(playerUUID);
            amountToCharge = isCurrentBidder
                ? (listing.buyoutPrice - listing.currentBid)
                : listing.buyoutPrice;

            // Deduct buyout amount
            if (!currency.withdraw(amountToCharge)) {
                return "Failed to deduct buyout amount.";
            }

            // Refund previous bidder if any AND they're not the buyer (no item - auction ended via buyout)
            if (listing.hasBids() && listing.highBidderUUID != null && !isCurrentBidder) {
                AuctionClaim refundClaim = AuctionClaim.createRefundClaim(
                    listing.highBidderUUID, listing.highBidderName, listing.id, listing.currentBid,
                    listing.item.getDisplayName(), playerName, null);
                addClaimToPlayer(listing.highBidderUUID, refundClaim);

                // Remove from previous bidder's active bids
                removeFromPlayerBids(listing.highBidderUUID, listing.id);

                sendNotificationToPlayer(listing.highBidderUUID, EnumNotificationType.AUCTION_OUTBID, listing.id,
                    "The auction for " + listing.item.getDisplayName() + " was bought out. Your bid has been refunded.");
            } else if (isCurrentBidder) {
                // Current bidder is buying out - just remove from their active bids
                removeFromPlayerBids(playerUUID, listing.id);
            }

            // Create claims
            AuctionClaim itemClaim = AuctionClaim.createItemWonClaim(playerUUID, playerName, listing.id, listing.item);
            addClaimToPlayer(playerUUID, itemClaim);

            long saleAmount = listing.buyoutPrice;
            long tax = (long) (saleAmount * ConfigMarket.SalesTaxPercent);
            long sellerReceives = saleAmount - tax;

            AuctionClaim currencyClaim = AuctionClaim.createCurrencyClaim(
                listing.sellerUUID, listing.sellerName, listing.id, sellerReceives,
                listing.item.getDisplayName(), playerName);
            if (listing.isGlobalListing) {
                addGlobalClaim(currencyClaim);
            } else {
                addClaimToPlayer(listing.sellerUUID, currencyClaim);
            }

            // Notifications
            if (!listing.isGlobalListing && listing.sellerUUID != null) {
                sendNotificationToPlayer(listing.sellerUUID, EnumNotificationType.AUCTION_SOLD, listing.id,
                    "Your " + listing.item.getDisplayName() + " was bought out for " + saleAmount + " " + ConfigMarket.CurrencyName + "!");
            }

            // Remove from seller's active listings
            if (!listing.isGlobalListing && listing.sellerUUID != null) {
                removeFromPlayerListings(listing.sellerUUID, listing.id);
            }

            listing.status = EnumAuctionStatus.ENDED;
            listing.highBidderUUID = playerUUID;
            listing.highBidderName = playerName;
            listing.currentBid = listing.buyoutPrice;

            markDirty();

            logAuction(EnumAuctionLogAction.BUYOUT, playerName, listing.item.getDisplayName(), listing.buyoutPrice,
                "Seller: " + listing.sellerName + ", Tax: " + tax + (listing.isGlobalListing ? ", Global listing" : ""));
        }

        return null; // Success
    }

    // =========================================
    // Claims - Now stored in PlayerData
    // =========================================

    /**
     * Get player claims from PlayerData.
     */
    public List<AuctionClaim> getPlayerClaims(EntityPlayer player) {
        PlayerData playerData = PlayerData.get(player);
        if (playerData == null) {
            return new ArrayList<>();
        }
        return playerData.tradeData.getClaimsList();
    }

    /**
     * Get player claims by UUID (for login notification).
     */
    public List<AuctionClaim> getPlayerClaims(UUID playerUUID) {
        EntityPlayerMP onlinePlayer = (EntityPlayerMP) PlayerDataController.getPlayerFromUUID(playerUUID);
        if (onlinePlayer != null) {
            return getPlayerClaims(onlinePlayer);
        }
        return new ArrayList<>();
    }

    /**
     * Paginated global claims used by the global auction admin GUI.
     */
    public List<AuctionClaim> getGlobalClaims(int page, int pageSize) {
        List<AuctionClaim> snapshot = getGlobalClaimsSnapshot();
        snapshot.sort((a, b) -> Long.compare(b.createdTime, a.createdTime));

        int safePage = Math.max(0, page);
        int safePageSize = Math.max(1, pageSize);
        int start = safePage * safePageSize;
        if (start >= snapshot.size()) {
            return new ArrayList<>();
        }
        int end = Math.min(start + safePageSize, snapshot.size());
        return new ArrayList<>(snapshot.subList(start, end));
    }

    public int getTotalGlobalClaims() {
        return getGlobalClaimsSnapshot().size();
    }

    public boolean hasGlobalClaims() {
        return getTotalGlobalClaims() > 0;
    }

    public String claimGlobalItem(String claimId, EntityPlayer player) {
        String listingId;
        String itemName;
        synchronized (globalClaims) {
            AuctionClaim claim = getGlobalClaimInternal(claimId);
            if (claim == null) {
                return "Global claim not found.";
            }
            if (!claim.type.isItem()) {
                return "This global claim is not an item claim.";
            }
            if (claim.item == null) {
                return "Item data is missing.";
            }

            // What a dead body is given is gone at the respawn
            if (!player.isEntityAlive()) {
                return "You are dead, so the claim is kept.";
            }

            // Check inventory space before adding (addItemStackToInventory mutates even on partial add)
            if (!canFitInInventory(player, claim.item)) {
                return "Not enough inventory space to claim this item.";
            }

            // Add to inventory (safe - we verified space above)
            player.inventory.addItemStackToInventory(claim.item.copy());

            listingId = claim.listingId;
            itemName = claim.item.getDisplayName();
            claimAndRemoveGlobal(claim.id);
        }
        cleanupListingIfComplete(listingId);
        markDirty();

        logAuction(EnumAuctionLogAction.CLAIMED, player.getCommandSenderName(), itemName, 0,
            "Global item claim");
        return null;
    }

    /**
     * Global currency claims are acknowledged/cleared and do not alter player balances.
     */
    public String claimGlobalCurrency(String claimId, EntityPlayer player) {
        String listingId;
        long currency;
        synchronized (globalClaims) {
            AuctionClaim claim = getGlobalClaimInternal(claimId);
            if (claim == null) {
                return "Global claim not found.";
            }
            if (!claim.type.isCurrency()) {
                return "This global claim is not a currency claim.";
            }

            listingId = claim.listingId;
            currency = claim.currency;
            claimAndRemoveGlobal(claim.id);
        }
        cleanupListingIfComplete(listingId);
        markDirty();

        logAuction(EnumAuctionLogAction.CLAIMED, player.getCommandSenderName(), ConfigMarket.CurrencyName, currency,
            "Global currency claim acknowledged (no balance change)");
        return null;
    }

    public String claimItem(String claimId, EntityPlayer player) {
        PlayerData playerData = PlayerData.get(player);
        if (playerData == null) {
            return "Could not access player data.";
        }

        AuctionClaim claim = playerData.tradeData.getClaimInternal(claimId);
        if (claim == null) {
            return "Claim not found.";
        }

        if (claim.claimed) {
            return "Already claimed.";
        }

        if (!claim.type.isItem()) {
            return "This is not an item claim.";
        }

        if (claim.item == null) {
            return "Item data is missing.";
        }

        // Fire auction claim event (cancelable)
        PlayerDataScript itemClaimHandler = ScriptController.Instance.getPlayerScripts(player);
        IPlayer iItemClaimer = (IPlayer) NpcAPI.Instance().getIEntity(player);
        AuctionEvent.ClaimEvent itemClaimEvent = new AuctionEvent.ClaimEvent(iItemClaimer, claim);
        if (EventHooks.onAuctionClaim(itemClaimHandler, itemClaimEvent)) {
            return "Claim was prevented.";
        }

        // What a dead body is given is gone at the respawn
        if (!player.isEntityAlive()) {
            return "You are dead, so the claim is kept.";
        }

        // Check inventory space before adding (addItemStackToInventory mutates even on partial add)
        if (!canFitInInventory(player, claim.item)) {
            return "Not enough inventory space to claim this item.";
        }

        // Add to inventory (safe - we verified space above)
        player.inventory.addItemStackToInventory(claim.item.copy());

        // Remove claim from player's auction data
        playerData.tradeData.claimAndRemove(claimId);
        playerData.updateClient = true;
        playerData.save();

        // Cleanup listing if no more claims
        cleanupListingIfComplete(claim.listingId);

        logAuction(EnumAuctionLogAction.CLAIMED, player.getCommandSenderName(), claim.item.getDisplayName(), 0, "Item claimed");

        return null; // Success
    }

    public String claimCurrency(String claimId, EntityPlayer player) {
        PlayerData playerData = PlayerData.get(player);
        if (playerData == null) {
            return "Could not access player data.";
        }

        AuctionClaim claim = playerData.tradeData.getClaimInternal(claimId);
        if (claim == null) {
            return "Claim not found.";
        }

        if (claim.claimed) {
            return "Already claimed.";
        }

        if (!claim.type.isCurrency()) {
            return "This is not a currency claim.";
        }

        // Fire auction claim event (cancelable)
        PlayerDataScript currencyClaimHandler = ScriptController.Instance.getPlayerScripts(player);
        IPlayer iCurrencyClaimer = (IPlayer) NpcAPI.Instance().getIEntity(player);
        AuctionEvent.ClaimEvent currencyClaimEvent = new AuctionEvent.ClaimEvent(iCurrencyClaimer, claim);
        if (EventHooks.onAuctionClaim(currencyClaimHandler, currencyClaimEvent)) {
            return "Claim was prevented.";
        }

        if (!playerData.tradeData.deposit(claim.currency)) {
            return "Failed to deposit currency.";
        }

        // Remove claim from player's auction data
        playerData.tradeData.claimAndRemove(claimId);
        playerData.updateClient = true;
        playerData.save();

        // Cleanup listing if no more claims
        cleanupListingIfComplete(claim.listingId);

        logAuction(EnumAuctionLogAction.CLAIMED, player.getCommandSenderName(), ConfigMarket.CurrencyName, claim.currency,
            claim.type == EnumClaimType.REFUND ? "Refund claimed" : "Sale proceeds claimed");

        return null; // Success
    }

    /**
     * Check if a player's inventory can fit the entire ItemStack without partial adds.
     * Unlike addItemStackToInventory, this does NOT mutate the inventory.
     */
    private boolean canFitInInventory(EntityPlayer player, ItemStack stack) {
        int remaining = stack.stackSize;
        int maxStack = stack.getMaxStackSize();
        ItemStack[] mainInventory = player.inventory.mainInventory;

        for (int i = 0; i < mainInventory.length; i++) {
            if (remaining <= 0) return true;

            ItemStack slot = mainInventory[i];
            if (slot == null) {
                remaining -= Math.min(remaining, maxStack);
            } else if (slot.getItem() == stack.getItem()
                    && slot.getItemDamage() == stack.getItemDamage()
                    && ItemStack.areItemStackTagsEqual(slot, stack)) {
                int spaceInSlot = maxStack - slot.stackSize;
                if (spaceInSlot > 0) {
                    remaining -= Math.min(remaining, spaceInSlot);
                }
            }
        }

        return remaining <= 0;
    }

    /**
     * Clean up a listing if it's ended and no longer needed.
     * Now just removes ended listings after some delay since claims are in PlayerData.
     */
    private void cleanupListingIfComplete(String listingId) {
        if (listingId == null || listingId.isEmpty()) return;

        AuctionListing listing = listings.get(listingId);
        if (listing == null) return;

        // Only cleanup ended/cancelled listings
        if (listing.status == EnumAuctionStatus.ACTIVE) return;

        // Remove ended listings (claims are now in PlayerData, not here)
        listings.remove(listingId);
        markDirty();
    }

    public int claimAll(EntityPlayer player) {
        int claimedCount = 0;
        List<AuctionClaim> playerClaims = getPlayerClaims(player);

        for (AuctionClaim claim : playerClaims) {
            String result;
            if (claim.type.isItem()) {
                result = claimItem(claim.id, player);
            } else {
                result = claimCurrency(claim.id, player);
            }
            if (result == null) {
                claimedCount++;
            }
        }

        return claimedCount;
    }

    // =========================================
    // Queries - Using Indexed Lookups
    // =========================================

    public List<AuctionListing> getActiveListings(AuctionFilter filter, int page, int pageSize) {
        List<AuctionListing> result = new ArrayList<>();

        for (AuctionListing listing : listings.values()) {
            if (listing.status != EnumAuctionStatus.ACTIVE) continue;
            if (listing.isExpired()) continue;

            // Apply search filter (searches item name AND seller name)
            if (filter.hasSearchText()) {
                String itemName = listing.item != null ? listing.item.getDisplayName() : "";
                String sellerName = listing.sellerName != null ? listing.sellerName : "";
                if (!filter.matchesSearch(itemName, sellerName)) continue;
            }

            result.add(listing);
        }

        // Sort
        sortListings(result, filter.sortBy);

        // Paginate
        int start = page * pageSize;
        int end = Math.min(start + pageSize, result.size());
        if (start >= result.size()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(result.subList(start, end));
    }

    private void sortListings(List<AuctionListing> list, EnumAuctionSort sortBy) {
        Comparator<AuctionListing> comparator;
        switch (sortBy) {
            case ENDING_SOON:
                comparator = Comparator.comparingLong(AuctionListing::getTimeRemaining);
                break;
            case PRICE_LOW:
                comparator = Comparator.comparingLong(AuctionListing::getEffectivePrice);
                break;
            case PRICE_HIGH:
                comparator = Comparator.comparingLong(AuctionListing::getEffectivePrice).reversed();
                break;
            case MOST_BIDS:
                comparator = Comparator.comparingInt(l -> -l.bidCount);
                break;
            case NEWEST:
            default:
                comparator = Comparator.comparingLong(l -> -l.createdTime);
                break;
        }
        list.sort(comparator);
    }

    public int getTotalActiveListings(AuctionFilter filter) {
        int count = 0;
        for (AuctionListing listing : listings.values()) {
            if (listing.status != EnumAuctionStatus.ACTIVE) continue;
            if (listing.isExpired()) continue;
            if (filter.hasSearchText()) {
                String itemName = listing.item != null ? listing.item.getDisplayName() : "";
                String sellerName = listing.sellerName != null ? listing.sellerName : "";
                if (!filter.matchesSearch(itemName, sellerName)) continue;
            }
            count++;
        }
        return count;
    }

    @Override
    public AuctionListing getListing(String listingId) {
        return listings.get(listingId);
    }

    /**
     * Get a player's current currency balance.
     */
    public long getPlayerBalance(EntityPlayer player) {
        PlayerData playerData = PlayerData.get(player);
        if (playerData == null || playerData.tradeData == null) {
            return 0;
        }
        return playerData.tradeData.getBalance();
    }

    /**
     * Get player listing count using index
     */
    public int getPlayerListingCount(UUID playerUUID) {
        Set<String> ids = playerListingIds.get(playerUUID);
        return ids != null ? ids.size() : 0;
    }

    /**
     * Get player's active listings using indexed lookup
     */
    public List<AuctionListing> getPlayerActiveListings(UUID playerUUID) {
        Set<String> listingIds = playerListingIds.get(playerUUID);
        if (listingIds == null || listingIds.isEmpty()) {
            return new ArrayList<>();
        }

        List<AuctionListing> result = new ArrayList<>();
        for (String listingId : listingIds) {
            AuctionListing listing = listings.get(listingId);
            if (listing != null && listing.status == EnumAuctionStatus.ACTIVE) {
                result.add(listing);
            }
        }
        return result;
    }

    /**
     * Get all active auctions where the player is currently the highest bidder.
     * Uses indexed lookup for O(1) access to player's bid set.
     */
    public List<AuctionListing> getPlayerActiveBids(UUID playerUUID) {
        Set<String> bidListingIds = playerBidIds.get(playerUUID);
        if (bidListingIds == null || bidListingIds.isEmpty()) {
            return new ArrayList<>();
        }

        List<AuctionListing> result = new ArrayList<>();
        for (String listingId : bidListingIds) {
            AuctionListing listing = listings.get(listingId);
            if (listing != null && listing.status == EnumAuctionStatus.ACTIVE &&
                listing.highBidderUUID != null && listing.highBidderUUID.equals(playerUUID)) {
                result.add(listing);
            }
        }
        return result;
    }

    /**
     * Get the total number of trade slots used by a player.
     * Includes active listings, active bids, and pending claims.
     */
    public int getPlayerTradeSlotCount(EntityPlayer player) {
        UUID playerUUID = player.getUniqueID();
        int count = 0;
        // Active listings
        Set<String> listingIds = playerListingIds.get(playerUUID);
        if (listingIds != null) count += listingIds.size();
        // Active bids
        Set<String> bidIds = playerBidIds.get(playerUUID);
        if (bidIds != null) count += bidIds.size();
        // Pending claims (from PlayerData)
        PlayerData playerData = PlayerData.get(player);
        if (playerData != null) {
            count += playerData.tradeData.getClaimCount();
        }
        return count;
    }

    /**
     * Get the total number of trade slots used by a player (UUID version).
     * For offline players, only returns listings + bids (claims are in their PlayerData).
     */
    public int getPlayerTradeSlotCount(UUID playerUUID) {
        int count = 0;
        // Active listings
        Set<String> listingIds = playerListingIds.get(playerUUID);
        if (listingIds != null) count += listingIds.size();
        // Active bids
        Set<String> bidIds = playerBidIds.get(playerUUID);
        if (bidIds != null) count += bidIds.size();
        // Can't get claims for offline player without loading their data
        return count;
    }

    /**
     * Get the maximum trade slots for a player.
     * Uses cached value if available, otherwise computes from permissions.
     */
    public int getMaxTradesForPlayer(EntityPlayer player) {
        UUID playerUUID = player.getUniqueID();

        // Check cache first
        Integer cached = playerMaxTradesCache.get(playerUUID);
        if (cached != null) {
            return cached;
        }

        // Compute and cache
        int maxTrades = computeMaxTradesForPlayer(player);
        playerMaxTradesCache.put(playerUUID, maxTrades);
        return maxTrades;
    }

    /**
     * Compute max trade slots from permissions.
     * Checks for customnpcs.auction.trades.X permissions where X is the slot count.
     * Uses the highest permission found, or DefaultMaxTrades if no permissions or lower.
     * Capped at MAX_TRADE_SLOTS (45).
     */
    private int computeMaxTradesForPlayer(EntityPlayer player) {
        // Check for unlimited permission
        if (CustomNpcsPermissions.hasCustomPermission(player, "customnpcs.auction.trades.*")) {
            return ConfigMarket.MAX_TRADE_SLOTS;
        }

        // Find highest allowed slot count from permissions
        int highestAllowed = 0;
        for (int i = 1; i <= ConfigMarket.MAX_TRADE_SLOTS; i++) {
            String perm = "customnpcs.auction.trades." + i;
            if (CustomNpcsPermissions.hasCustomPermission(player, perm)) {
                highestAllowed = i;
            }
        }

        // Use default if no permissions found or permission is lower than default
        if (highestAllowed == 0 || highestAllowed < ConfigMarket.DefaultMaxTrades) {
            highestAllowed = ConfigMarket.DefaultMaxTrades;
        }

        // Cap at maximum
        return Math.min(highestAllowed, ConfigMarket.MAX_TRADE_SLOTS);
    }

    /**
     * Refresh a player's cached max trades (call when permissions change).
     */
    public void refreshPlayerMaxTrades(EntityPlayer player) {
        UUID playerUUID = player.getUniqueID();
        int maxTrades = computeMaxTradesForPlayer(player);
        playerMaxTradesCache.put(playerUUID, maxTrades);
    }

    /**
     * Clear a player's cached max trades (call on logout).
     */
    public void clearPlayerMaxTradesCache(UUID playerUUID) {
        playerMaxTradesCache.remove(playerUUID);
    }

    // =========================================
    // Notifications
    // =========================================

    /**
     * Send a notification to a player.
     * If player is online, sends immediately. Otherwise, discards (claims will notify on login).
     */
    private void sendNotificationToPlayer(UUID playerUUID, EnumNotificationType type, String listingId, String message) {
        // Try to send immediately if player is online
        EntityPlayerMP player = (EntityPlayerMP) PlayerDataController.getPlayerFromUUID(playerUUID);
        if (player != null) {
            sendNotificationMessage(player, type, message);
        }
        // If offline, no need to store - they'll get notified about claims on login
    }

    /**
     * Send a notification chat message to a player.
     */
    private void sendNotificationMessage(EntityPlayerMP player, EnumNotificationType type, String message) {
        EnumChatFormatting color;
        switch (type) {
            case AUCTION_WON:
            case AUCTION_SOLD:
                color = EnumChatFormatting.GREEN;
                break;
            case AUCTION_OUTBID:
                color = EnumChatFormatting.YELLOW;
                break;
            case AUCTION_EXPIRED:
                color = EnumChatFormatting.RED;
                break;
            default:
                color = EnumChatFormatting.GRAY;
        }
        player.addChatMessage(new ChatComponentText(
            EnumChatFormatting.GOLD + "[Auction] " + color + message));
    }

    public void onPlayerLogin(EntityPlayer player) {
        // Cache player's max trades permission
        refreshPlayerMaxTrades(player);

        // Process expired claims for this player
        PlayerData playerData = PlayerData.get(player);
        if (playerData != null) {
            int expired = playerData.tradeData.processExpiredClaims();
            if (expired > 0) {
                playerData.updateClient = true;
                playerData.save();
                logAuction(EnumAuctionLogAction.CLAIM_EXPIRED, player.getCommandSenderName(), "Multiple", expired,
                    expired + " claims expired on login");
            }
        }

        // Check for pending claims and notify
        List<AuctionClaim> claims = getPlayerClaims(player);
        if (!claims.isEmpty()) {
            int itemClaims = 0;
            int currencyClaims = 0;
            long totalCurrency = 0;

            for (AuctionClaim claim : claims) {
                if (claim.type.isItem()) {
                    itemClaims++;
                } else {
                    currencyClaims++;
                    totalCurrency += claim.currency;
                }
            }

            StringBuilder msg = new StringBuilder();
            msg.append(EnumChatFormatting.GOLD).append("[Auction] ");
            msg.append(EnumChatFormatting.YELLOW).append("You have ");

            if (itemClaims > 0 && currencyClaims > 0) {
                msg.append(itemClaims).append(" item(s) and ");
                msg.append(String.format("%,d", totalCurrency)).append(" ").append(ConfigMarket.CurrencyName);
            } else if (itemClaims > 0) {
                msg.append(itemClaims).append(" item(s)");
            } else {
                msg.append(String.format("%,d", totalCurrency)).append(" ").append(ConfigMarket.CurrencyName);
            }
            msg.append(" to claim!");

            player.addChatMessage(new ChatComponentText(msg.toString()));
        }

        // Notify admins with permission about pending global claims.
        if (CustomNpcsPermissions.hasCustomPermission(player, "customnpcs.global.auction")) {
            List<AuctionClaim> global = getGlobalClaimsSnapshot();
            if (!global.isEmpty()) {
                int itemClaims = 0;
                int currencyClaims = 0;
                for (AuctionClaim claim : global) {
                    if (claim.type.isItem()) {
                        itemClaims++;
                    } else {
                        currencyClaims++;
                    }
                }

                StringBuilder msg = new StringBuilder();
                msg.append(EnumChatFormatting.GOLD).append("[Auction] ");
                msg.append(EnumChatFormatting.AQUA).append("Global claims available: ");
                msg.append(EnumChatFormatting.GREEN).append(itemClaims).append(" item claim(s)");
                msg.append(EnumChatFormatting.GRAY).append(", ");
                msg.append(EnumChatFormatting.YELLOW).append(currencyClaims).append(" currency claim(s)");
                player.addChatMessage(new ChatComponentText(msg.toString()));
            }
        }
    }

    public void onPlayerLogout(UUID playerUUID) {
        // Clear cached permission
        clearPlayerMaxTradesCache(playerUUID);
    }

    // =========================================
    // Logging
    // =========================================

    private void logAuction(EnumAuctionLogAction action, String playerName, String itemName, long amount, String details) {
        if (!action.shouldLog()) return;

        String logMessage = String.format("[AUCTION:%s] Player: %s, Item: %s, Amount: %d, Details: %s",
            action.name(), playerName, itemName, amount, details);
        LogWriter.info(logMessage);
    }

    // =========================================
    // Save / Load - Async on CNPC+ Thread
    // =========================================

    /**
     * Mark data as dirty - will be saved on next save cycle
     */
    private void markDirty() {
        dirty.set(true);
    }

    /**
     * Save synchronously - used for server shutdown
     */
    public void save() {
        if (!dirty.compareAndSet(true, false)) {
            return; // Nothing to save
        }
        saveInternal();
    }

    /**
     * Save asynchronously on CNPC+ thread
     */
    public void saveAsync() {
        if (!dirty.compareAndSet(true, false)) {
            return; // Nothing to save
        }

        if (!saving.compareAndSet(false, true)) {
            // Another save is in progress, mark dirty again
            dirty.set(true);
            return;
        }

        // Take a snapshot of the data for async save
        final NBTTagCompound compound = writeToNBT(new NBTTagCompound());

        CustomNPCsThreader.customNPCThread.execute(() -> {
            try {
                saveToFile(compound);
            } catch (Exception e) {
                LogWriter.error("Error saving auction data asynchronously", e);
                // Mark dirty again so we retry
                dirty.set(true);
            } finally {
                saving.set(false);
            }
        });
    }

    /**
     * Internal synchronous save
     */
    private void saveInternal() {
        try {
            NBTTagCompound compound = writeToNBT(new NBTTagCompound());
            saveToFile(compound);
        } catch (Exception e) {
            LogWriter.error("Error saving auction data", e);
        }
    }

    private void saveToFile(NBTTagCompound compound) {
        try {
            File saveDir = CustomNpcs.getWorldSaveDirectory();
            if (saveDir == null) return;

            File fileNew = new File(saveDir, "auction.dat_new");
            File fileOld = new File(saveDir, "auction.dat_old");
            File fileCurrent = new File(saveDir, "auction.dat");

            try (FileOutputStream fos = new FileOutputStream(fileNew)) {
                CompressedStreamTools.writeCompressed(compound, fos);
            }

            // Backup rotation
            if (fileOld.exists()) fileOld.delete();
            if (fileCurrent.exists()) fileCurrent.renameTo(fileOld);
            if (fileCurrent.exists()) fileCurrent.delete();
            fileNew.renameTo(fileCurrent);
            if (fileNew.exists()) fileNew.delete();

        } catch (Exception e) {
            LogWriter.error("Error saving auction data to file", e);
        }
    }

    public void load() {
        listings.clear();
        globalClaims.clear();
        playerListingIds.clear();
        playerBidIds.clear();

        File saveDir = CustomNpcs.getWorldSaveDirectory();
        if (saveDir == null) return;
        filePath = saveDir.getAbsolutePath();

        // Try current file
        try {
            File file = new File(saveDir, "auction.dat");
            if (file.exists()) {
                loadFromFile(file);
                rebuildIndices();
                return;
            }
        } catch (Exception e) {
            LogWriter.error("Error loading auction.dat, trying backup", e);
        }

        // Try backup file
        try {
            File file = new File(saveDir, "auction.dat_old");
            if (file.exists()) {
                loadFromFile(file);
                rebuildIndices();
                LogWriter.info("Loaded auction data from backup file");
            }
        } catch (Exception e) {
            LogWriter.error("Error loading auction.dat_old", e);
        }
    }

    /**
     * Rebuild all indices from loaded data
     */
    private void rebuildIndices() {
        playerListingIds.clear();
        playerBidIds.clear();

        // Index listings
        for (AuctionListing listing : listings.values()) {
            if (listing.status == EnumAuctionStatus.ACTIVE) {
                if (!listing.isGlobalListing && listing.sellerUUID != null) {
                    addToPlayerListings(listing.sellerUUID, listing.id);
                }
                if (listing.highBidderUUID != null) {
                    addToPlayerBids(listing.highBidderUUID, listing.id);
                }
            }
        }

        // Claims are now stored in PlayerData, not indexed here
        LogWriter.info("Rebuilt auction indices: " + playerListingIds.size() + " sellers, " +
            playerBidIds.size() + " bidders");
    }

    private void loadFromFile(File file) throws Exception {
        NBTTagCompound compound;
        try (FileInputStream fis = new FileInputStream(file)) {
            compound = CompressedStreamTools.readCompressed(fis);
        }
        readFromNBT(compound);
    }

    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        // Listings + global claims (player claims are stored in PlayerData)
        NBTTagList listingsList = new NBTTagList();
        for (AuctionListing listing : listings.values()) {
            listingsList.appendTag(listing.writeToNBT(new NBTTagCompound()));
        }
        compound.setTag("Listings", listingsList);

        NBTTagList globalClaimsList = new NBTTagList();
        for (AuctionClaim claim : globalClaims) {
            if (claim != null && !claim.claimed) {
                globalClaimsList.appendTag(claim.writeToNBT(new NBTTagCompound()));
            }
        }
        compound.setTag("GlobalClaims", globalClaimsList);

        return compound;
    }

    public void readFromNBT(NBTTagCompound compound) {
        globalClaims.clear();

        NBTTagList listingsList = compound.getTagList("Listings", 10);
        for (int i = 0; i < listingsList.tagCount(); i++) {
            AuctionListing listing = AuctionListing.fromNBT(listingsList.getCompoundTagAt(i));
            listings.put(listing.id, listing);
        }

        if (compound.hasKey("GlobalClaims")) {
            NBTTagList claimsList = compound.getTagList("GlobalClaims", 10);
            for (int i = 0; i < claimsList.tagCount(); i++) {
                AuctionClaim claim = AuctionClaim.fromNBT(claimsList.getCompoundTagAt(i));
                if (!claim.claimed) {
                    globalClaims.add(claim);
                }
            }
        }
    }

    // =========================================
    // IAuctionHandler Implementation
    // =========================================

    @Override
    public boolean isEnabled() {
        return ConfigMarket.AuctionEnabled;
    }

    @Override
    public IAuctionListing[] getActiveListings() {
        List<AuctionListing> active = new ArrayList<>();
        for (AuctionListing listing : listings.values()) {
            if (listing.status == EnumAuctionStatus.ACTIVE && !listing.isExpired()) {
                active.add(listing);
            }
        }
        return active.toArray(new IAuctionListing[0]);
    }

    @Override
    public IAuctionListing[] getListingsBySeller(String sellerUUID) {
        if (sellerUUID == null) return new IAuctionListing[0];
        try {
            UUID uuid = UUID.fromString(sellerUUID);
            List<AuctionListing> result = getPlayerActiveListings(uuid);
            return result.toArray(new IAuctionListing[0]);
        } catch (IllegalArgumentException e) {
            return new IAuctionListing[0];
        }
    }

    @Override
    public IAuctionListing[] getListingsByBidder(String bidderUUID) {
        if (bidderUUID == null) return new IAuctionListing[0];
        try {
            UUID uuid = UUID.fromString(bidderUUID);
            List<AuctionListing> result = getPlayerActiveBids(uuid);
            return result.toArray(new IAuctionListing[0]);
        } catch (IllegalArgumentException e) {
            return new IAuctionListing[0];
        }
    }

    @Override
    public int getActiveListingCount() {
        int count = 0;
        for (AuctionListing listing : listings.values()) {
            if (listing.status == EnumAuctionStatus.ACTIVE && !listing.isExpired()) {
                count++;
            }
        }
        return count;
    }

    @Override
    public IAuctionListing createListing(IPlayer<?> player, IItemStack item, long startingPrice, long buyoutPrice) {
        if (player == null || item == null) return null;
        EntityPlayer entityPlayer = (EntityPlayer) player.getMCEntity();
        ItemStack mcItem = item.getMCItemStack();
        String result = createListing(entityPlayer, mcItem, startingPrice, buyoutPrice);
        if (result != null) {
            return null; // Failed
        }
        // Find the just-created listing
        Set<String> playerListings = playerListingIds.get(entityPlayer.getUniqueID());
        if (playerListings != null && !playerListings.isEmpty()) {
            // Get the most recent one
            long latestTime = 0;
            AuctionListing latestListing = null;
            for (String id : playerListings) {
                AuctionListing listing = listings.get(id);
                if (listing != null && listing.createdTime > latestTime) {
                    latestTime = listing.createdTime;
                    latestListing = listing;
                }
            }
            return latestListing;
        }
        return null;
    }

    @Override
    public String placeBid(String listingId, IPlayer<?> player, long amount) {
        if (player == null) return "Player is null";
        EntityPlayer entityPlayer = (EntityPlayer) player.getMCEntity();
        return placeBid(listingId, entityPlayer, amount);
    }

    @Override
    public String buyout(String listingId, IPlayer<?> player) {
        if (player == null) return "Player is null";
        EntityPlayer entityPlayer = (EntityPlayer) player.getMCEntity();
        return buyout(listingId, entityPlayer);
    }

    @Override
    public String cancelListing(String listingId, IPlayer<?> player, boolean isAdmin) {
        if (player == null) return "Player is null";
        EntityPlayer entityPlayer = (EntityPlayer) player.getMCEntity();
        return cancelListing(listingId, entityPlayer, isAdmin);
    }

    @Override
    public long getListingFee() {
        return ConfigMarket.ListingFee;
    }

    @Override
    public double getSalesTaxPercent() {
        return ConfigMarket.SalesTaxPercent;
    }

    @Override
    public double getMinBidIncrementPercent() {
        return ConfigMarket.MinBidIncrementPercent;
    }

    @Override
    public int getAuctionDurationHours() {
        return ConfigMarket.AuctionDurationHours;
    }

    @Override
    public int getSnipeProtectionMinutes() {
        return ConfigMarket.SnipeProtectionMinutes;
    }

    @Override
    public String getCurrencyName() {
        return ConfigMarket.CurrencyName;
    }

    @Override
    public long getMinimumListingPrice() {
        return ConfigMarket.MinimumListingPrice;
    }

    @Override
    public IAuctionListing[] searchListings(String searchText) {
        if (searchText == null || searchText.trim().isEmpty()) {
            return getActiveListings();
        }
        String search = searchText.toLowerCase().trim();
        List<AuctionListing> result = new ArrayList<>();
        for (AuctionListing listing : listings.values()) {
            if (listing.status != EnumAuctionStatus.ACTIVE || listing.isExpired()) continue;
            String itemName = listing.item != null ? listing.item.getDisplayName().toLowerCase() : "";
            String sellerName = listing.sellerName != null ? listing.sellerName.toLowerCase() : "";
            if (itemName.contains(search) || sellerName.contains(search)) {
                result.add(listing);
            }
        }
        return result.toArray(new IAuctionListing[0]);
    }

    // =========================================
    // Admin Methods
    // =========================================

    public List<AuctionListing> getAllListings() {
        return new ArrayList<>(listings.values());
    }

    /**
     * Admin management flow for listings.
     * cancelCompletely=false: stop listing and return assets to the original owners' claim pools.
     * cancelCompletely=true: cancel listing and route assets to global claims.
     */
    public String adminStopListingToGlobal(String listingId, EntityPlayer admin, boolean cancelCompletely) {
        AuctionListing listing = listings.get(listingId);
        if (listing == null) {
            return "Listing not found.";
        }
        if (admin == null) {
            return "Admin player is missing.";
        }

        synchronized (listing) {
            if (!listing.status.canCancel()) {
                return "This auction cannot be managed.";
            }

            String itemName = listing.item != null ? listing.item.getDisplayName() : "Unknown Item";

            // Return active highest bid - always refund to the actual bidder
            if (listing.hasBids() && listing.highBidderUUID != null) {
                AuctionClaim refundClaim = AuctionClaim.createRefundClaim(
                    listing.highBidderUUID, listing.highBidderName, listing.id, listing.currentBid, itemName,
                    listing.sellerName, null);
                addClaimToPlayer(listing.highBidderUUID, refundClaim);
                removeFromPlayerBids(listing.highBidderUUID, listing.id);
            }

            // Return the listed item.
            if (listing.item != null) {
                AuctionClaim itemClaim;
                if (cancelCompletely || listing.sellerUUID == null) {
                    itemClaim = AuctionClaim.createItemReturnedClaim(
                        null, "Global", listing.id, listing.item);
                    addGlobalClaim(itemClaim);
                } else {
                    itemClaim = AuctionClaim.createItemReturnedClaim(
                        listing.sellerUUID, listing.sellerName, listing.id, listing.item);
                    addClaimToPlayer(listing.sellerUUID, itemClaim);
                }
            }

            if (!listing.isGlobalListing && listing.sellerUUID != null) {
                removeFromPlayerListings(listing.sellerUUID, listing.id);
            }

            listing.status = cancelCompletely ? EnumAuctionStatus.CANCELLED : EnumAuctionStatus.ENDED;
            markDirty();

            logAuction(EnumAuctionLogAction.CANCELLED, admin.getCommandSenderName(), itemName, listing.currentBid,
                (cancelCompletely ? "Admin cancelled to global claims" : "Admin stopped to owner claims") +
                    ", OriginalSeller: " + listing.sellerName);
        }

        return null;
    }

    public void adminCancelListing(String listingId, EntityPlayer admin, String reason) {
        AuctionListing listing = listings.get(listingId);
        String itemName = listing != null && listing.item != null ? listing.item.getDisplayName() : "Unknown";
        adminStopListingToGlobal(listingId, admin, true);
        if (reason != null && !reason.isEmpty()) {
            logAuction(EnumAuctionLogAction.CANCELLED, admin.getCommandSenderName(), itemName, 0, "Admin cancel - Reason: " + reason);
        }
    }

    public void clearEndedListings() {
        // Remove ended/cancelled listings (claims are in PlayerData now)
        listings.entrySet().removeIf(entry ->
            entry.getValue().status == EnumAuctionStatus.CLAIMED ||
                entry.getValue().status == EnumAuctionStatus.ENDED ||
                entry.getValue().status == EnumAuctionStatus.CANCELLED);

        // Rebuild indices
        rebuildIndices();
        markDirty();
    }

    /**
     * Check if a player is the seller of a listing.
     * Used for GUI visibility checks.
     */
    public boolean isPlayerSeller(String listingId, UUID playerUUID) {
        AuctionListing listing = listings.get(listingId);
        return listing != null && listing.isSeller(playerUUID);
    }

    /**
     * Reload the item blacklist from config.
     */
    public void reloadBlacklist() {
        AuctionBlacklist.reload();
    }

    /**
     * Check if an item is blacklisted.
     */
    public boolean isItemBlacklisted(ItemStack item) {
        return AuctionBlacklist.isBlacklisted(item);
    }
}
