package io.github.vorix.godbound;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.stream.Collectors;

public final class GodboundPlugin extends JavaPlugin implements Listener, TabExecutor {

    private NamespacedKey artifactKey;
    private NamespacedKey altarKey;
    private NamespacedKey essenceKey;
    private NamespacedKey relicKey;

    private final Map<God, UUID> owners = new EnumMap<>(God.class);
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Set<God> created = EnumSet.noneOf(God.class);

    private static final String PREFIX = "§8[§6GODBOUND§8] §r";
    private static final int[] ALTAR_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22};

    @Override
    public void onEnable() {
        saveDefaultConfig();
        artifactKey = new NamespacedKey(this, "god_artifact");
        altarKey = new NamespacedKey(this, "divine_altar");
        essenceKey = new NamespacedKey(this, "divine_essence");
        relicKey = new NamespacedKey(this, "divine_relic");

        loadRegistry();
        Objects.requireNonNull(getCommand("godbound")).setExecutor(this);
        Objects.requireNonNull(getCommand("godbound")).setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);

        getServer().getScheduler().runTaskTimer(this, this::refreshGodPassives, 20L, 40L);
        getLogger().info("GODBOUND enabled. " + God.values().length + " Gods registered.");
    }

    @Override
    public void onDisable() {
        saveRegistry();
    }

    private void loadRegistry() {
        for (String name : getConfig().getStringList("registry.created")) {
            God god = God.fromId(name);
            if (god != null) created.add(god);
        }
        if (getConfig().isConfigurationSection("registry.owners")) {
            for (String key : Objects.requireNonNull(getConfig().getConfigurationSection("registry.owners")).getKeys(false)) {
                God god = God.fromId(key);
                String value = getConfig().getString("registry.owners." + key);
                if (god != null && value != null) {
                    try {
                        owners.put(god, UUID.fromString(value));
                    } catch (IllegalArgumentException ignored) {
                        getLogger().warning("Ignoring invalid owner UUID for " + key);
                    }
                }
            }
        }
    }

    private void saveRegistry() {
        getConfig().set("registry.created", created.stream().map(God::id).collect(Collectors.toList()));
        getConfig().set("registry.owners", null);
        for (Map.Entry<God, UUID> entry : owners.entrySet()) {
            getConfig().set("registry.owners." + entry.getKey().id(), entry.getValue().toString());
        }
        saveConfig();
    }

    private String locationKey(Location location) {
        return location.getWorld().getUID() + ":" + location.getBlockX() + ":" + location.getBlockY() + ":" + location.getBlockZ();
    }

    private boolean isAltar(Location location) {
        return getConfig().getStringList("altars").contains(locationKey(location));
    }

    private void registerAltar(Location location) {
        List<String> altars = getConfig().getStringList("altars");
        String key = locationKey(location);
        if (!altars.contains(key)) altars.add(key);
        getConfig().set("altars", altars);
        saveConfig();
    }

    private void unregisterAltar(Location location) {
        List<String> altars = getConfig().getStringList("altars");
        altars.remove(locationKey(location));
        getConfig().set("altars", altars);
        saveConfig();
    }

    private ItemStack namedItem(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(ChatColor.stripColor(name), NamedTextColor.GOLD));
        meta.lore(lore.stream().map(line -> Component.text(ChatColor.stripColor(line), NamedTextColor.GRAY)).toList());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack altarItem() {
        ItemStack item = namedItem(Material.ENCHANTING_TABLE, "§6Divine Altar",
                List.of("§7Place this block to create", "§7a GODBOUND crafting altar.", "§eRight-click to open."));
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(altarKey, PersistentDataType.BYTE, (byte) 1);
        meta.setCustomModelData(3012);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack essenceItem(int amount) {
        ItemStack item = namedItem(Material.AMETHYST_SHARD, "§dDivine Essence",
                List.of("§7A condensed fragment of divine power.", "§8GODBOUND crafting ingredient"));
        item.setAmount(Math.max(1, Math.min(64, amount)));
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(essenceKey, PersistentDataType.BYTE, (byte) 1);
        meta.setCustomModelData(3001);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack relicItem(God god, int amount) {
        ItemStack item = namedItem(god.relicMaterial, "§b" + god.relicName,
                List.of("§7A rare relic attuned to " + god.displayName + ".", "§8GODBOUND crafting ingredient"));
        item.setAmount(Math.max(1, Math.min(64, amount)));
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(relicKey, PersistentDataType.STRING, god.id());
        meta.setCustomModelData(2001 + god.ordinal());
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack artifactItem(God god) {
        ItemStack item = namedItem(god.material, "§6§l" + god.displayName + " Artifact",
                List.of("§7Divine Artifact", "§8God: §f" + god.displayName,
                        "§7Passive: §f" + god.passiveDescription,
                        "§7Ultimate: §f" + god.ultimateName,
                        "§eRight-click to unleash your ultimate.",
                        "§8Only one God Artifact may be owned per player."));
        ItemMeta meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(artifactKey, PersistentDataType.STRING, god.id());
        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        meta.setUnbreakable(true);
        meta.setCustomModelData(1001 + god.ordinal());
        item.setItemMeta(meta);
        return item;
    }

    private God getArtifact(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(artifactKey, PersistentDataType.STRING);
        return id == null ? null : God.fromId(id);
    }

    private boolean isEssence(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(essenceKey, PersistentDataType.BYTE);
    }

    private God getRelic(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(relicKey, PersistentDataType.STRING);
        return id == null ? null : God.fromId(id);
    }

    private God ownedGod(UUID playerId) {
        for (Map.Entry<God, UUID> entry : owners.entrySet()) {
            if (entry.getValue().equals(playerId)) return entry.getKey();
        }
        return null;
    }

    private void refreshGodPassives() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            God god = ownedGod(player.getUniqueId());
            if (god == null || !hasArtifact(player, god)) continue;
            applyMaxHealth(player, god);
            applyPassive(player, god);
        }
    }

    private boolean hasArtifact(Player player, God god) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (getArtifact(item) == god) return true;
        }
        return false;
    }

    private void applyMaxHealth(Player player, God god) {
        var attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute != null) {
            double desired = god == God.UNTITLED ? 40.0 : 20.0;
            if (attribute.getBaseValue() != desired) {
                attribute.setBaseValue(desired);
                if (player.getHealth() > desired) player.setHealth(desired);
            }
        }
    }

    private void applyPassive(Player player, God god) {
        switch (god) {
            case SOLARIS -> addEffect(player, PotionEffectType.STRENGTH, 1);
            case ABYSS -> addEffect(player, PotionEffectType.SPEED, 1);
            case VERDANT -> addEffect(player, PotionEffectType.REGENERATION, 0);
            case TIDAL -> {
                if (player.isInWaterOrRain()) {
                    addEffect(player, PotionEffectType.DOLPHINS_GRACE, 0);
                    addEffect(player, PotionEffectType.WATER_BREATHING, 0);
                }
            }
            case AEGIS -> addEffect(player, PotionEffectType.RESISTANCE, 0);
            case TEMPEST -> addEffect(player, PotionEffectType.JUMP_BOOST, 1);
            case FORGE -> addEffect(player, PotionEffectType.HASTE, 1);
            case ORACLE -> addEffect(player, PotionEffectType.NIGHT_VISION, 0);
            case FROST -> addEffect(player, PotionEffectType.FIRE_RESISTANCE, 0);
            case PHOENIX -> addEffect(player, PotionEffectType.ABSORPTION, 0);
            case UNTITLED -> { addEffect(player, PotionEffectType.STRENGTH, 1); addEffect(player, PotionEffectType.SPEED, 1); addEffect(player, PotionEffectType.RESISTANCE, 0); }
        }
    }

    private void addEffect(Player player, PotionEffectType type, int amplifier) {
        PotionEffect current = player.getPotionEffect(type);
        if (current == null || current.getAmplifier() <= amplifier) {
            player.addPotionEffect(new PotionEffect(type, 80, amplifier, true, false, true));
        }
    }

    private void removeGodEffects(Player player, God god) {
        switch (god) {
            case SOLARIS -> player.removePotionEffect(PotionEffectType.STRENGTH);
            case ABYSS -> player.removePotionEffect(PotionEffectType.SPEED);
            case VERDANT -> player.removePotionEffect(PotionEffectType.REGENERATION);
            case TIDAL -> {
                player.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
                player.removePotionEffect(PotionEffectType.WATER_BREATHING);
            }
            case AEGIS -> player.removePotionEffect(PotionEffectType.RESISTANCE);
            case TEMPEST -> player.removePotionEffect(PotionEffectType.JUMP_BOOST);
            case FORGE -> player.removePotionEffect(PotionEffectType.HASTE);
            case ORACLE -> player.removePotionEffect(PotionEffectType.NIGHT_VISION);
            case FROST -> player.removePotionEffect(PotionEffectType.FIRE_RESISTANCE);
            case PHOENIX -> player.removePotionEffect(PotionEffectType.ABSORPTION);
            case UNTITLED -> { player.removePotionEffect(PotionEffectType.STRENGTH); player.removePotionEffect(PotionEffectType.SPEED); player.removePotionEffect(PotionEffectType.RESISTANCE); var attribute = player.getAttribute(Attribute.MAX_HEALTH); if (attribute != null) { attribute.setBaseValue(20.0); if (player.getHealth() > 20.0) player.setHealth(20.0); } }
        }
    }

    @EventHandler
    public void onAltarPlace(BlockPlaceEvent event) {
        ItemStack item = event.getItemInHand();
        if (item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(altarKey, PersistentDataType.BYTE)) {
            registerAltar(event.getBlockPlaced().getLocation());
            event.getPlayer().sendMessage(PREFIX + "§6Divine Altar placed. Right-click to open it.");
            event.getBlockPlaced().getWorld().playSound(event.getBlockPlaced().getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.2f);
        }
    }

    @EventHandler
    public void onAltarBreak(BlockBreakEvent event) {
        if (isAltar(event.getBlock().getLocation())) {
            unregisterAltar(event.getBlock().getLocation());
            event.getPlayer().sendMessage(PREFIX + "§cDivine Altar removed.");
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null
                && isAltar(event.getClickedBlock().getLocation())) {
            event.setCancelled(true);
            openAltar(event.getPlayer());
            return;
        }

        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItemInMainHand();
        God god = getArtifact(held);
        if (god == null || !Objects.equals(owners.get(god), player.getUniqueId())) return;
        event.setCancelled(true);
        useUltimate(player, god);
    }

    private void openAltar(Player player) {
        AltarHolder holder = new AltarHolder();
        Inventory inventory = Bukkit.createInventory(holder, 27, Component.text("GODBOUND | Divine Altar"));
        holder.inventory = inventory;

        ItemStack filler = namedItem(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inventory.getSize(); i++) inventory.setItem(i, filler);

        for (int i = 0; i < God.values().length; i++) {
            God god = God.values()[i];
            ItemStack icon;
            UUID owner = owners.get(god);
            if (owner != null) {
                OfflinePlayer offline = Bukkit.getOfflinePlayer(owner);
                icon = namedItem(Material.BARRIER, "§c" + god.displayName + " — Claimed",
                        List.of("§7Owner: §f" + (offline.getName() == null ? owner.toString().substring(0, 8) : offline.getName()),
                                "§7This artifact is already in the world."));
            } else if (created.contains(god)) {
                icon = namedItem(Material.ENDER_EYE, "§e" + god.displayName + " — Unclaimed",
                        List.of("§7The artifact already exists.", "§7Find it or recover it from the world."));
            } else {
                icon = namedItem(god.material, "§6" + god.displayName,
                        List.of("§7Passive: §f" + god.passiveDescription,
                                "§7Ultimate: §f" + god.ultimateName,
                                "§7Requires: §d1 Divine Essence",
                                "§7          §b1 " + god.relicName,
                                "§7          §f1 Nether Star",
                                "§eClick to craft"));
            }
            inventory.setItem(ALTAR_SLOTS[i], icon);
        }
        player.openInventory(inventory);
    }

    @EventHandler
    public void onAltarClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof AltarHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        for (int i = 0; i < ALTAR_SLOTS.length; i++) {
            if (slot == ALTAR_SLOTS[i]) {
                craftGod(player, God.values()[i]);
                return;
            }
        }
    }

    @EventHandler
    public void onAltarDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AltarHolder) event.setCancelled(true);
    }

    private void craftGod(Player player, God god) {
        if (created.contains(god)) {
            player.sendMessage(PREFIX + "§cThat Divine Artifact already exists.");
            return;
        }
        if (ownedGod(player.getUniqueId()) != null) {
            player.sendMessage(PREFIX + "§cYou already possess a Divine Artifact.");
            return;
        }
        if (!hasIngredient(player, this::isEssence) || !hasIngredient(player, item -> getRelic(item) == god)
                || !hasIngredient(player, item -> item != null && item.getType() == Material.NETHER_STAR && getArtifact(item) == null)) {
            player.sendMessage(PREFIX + "§cYou do not have all the required ingredients.");
            player.sendMessage("§7Required: §dDivine Essence§7, §b" + god.relicName + "§7, and §fNether Star§7.");
            return;
        }

        removeIngredient(player, this::isEssence);
        removeIngredient(player, item -> getRelic(item) == god);
        removeIngredient(player, item -> item != null && item.getType() == Material.NETHER_STAR && getArtifact(item) == null);

        created.add(god);
        owners.put(god, player.getUniqueId());
        ItemStack artifact = artifactItem(god);
        HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(artifact);
        leftovers.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
        saveRegistry();

        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage("§8§m------------------------------");
        Bukkit.broadcastMessage("§6§lA GOD HAS RISEN");
        Bukkit.broadcastMessage("§f" + player.getName() + " §7has claimed §6" + god.displayName + "§7!");
        Bukkit.broadcastMessage("§8§m------------------------------");
        Bukkit.broadcastMessage("");
        player.closeInventory();
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 0.8f);
        player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0, 1, 0), 50, 0.7, 1, 0.7, 0.2);
    }

    private boolean hasIngredient(Player player, java.util.function.Predicate<ItemStack> predicate) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && predicate.test(item) && item.getAmount() > 0) return true;
        }
        return false;
    }

    private void removeIngredient(Player player, java.util.function.Predicate<ItemStack> predicate) {
        for (int i = 0; i < player.getInventory().getSize(); i++) {
            ItemStack item = player.getInventory().getItem(i);
            if (item != null && predicate.test(item)) {
                if (item.getAmount() > 1) item.setAmount(item.getAmount() - 1);
                else player.getInventory().setItem(i, null);
                return;
            }
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        God god = ownedGod(player.getUniqueId());
        if (god == null) return;

        ItemStack found = null;
        for (ItemStack drop : event.getDrops()) {
            if (getArtifact(drop) == god) {
                found = drop;
                break;
            }
        }
        if (found == null) {
            for (int i = 0; i < player.getInventory().getSize(); i++) {
                ItemStack item = player.getInventory().getItem(i);
                if (getArtifact(item) == god) {
                    found = item.clone();
                    player.getInventory().setItem(i, null);
                    break;
                }
            }
            if (found != null) event.getDrops().add(found);
        }
        owners.remove(god);
        removeGodEffects(player, god);
        saveRegistry();
        Bukkit.broadcastMessage(PREFIX + "§c" + player.getName() + " §7has fallen. §6" + god.displayName + "§7 is now unclaimed!");
    }

    @EventHandler
    public void onArtifactPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        ItemStack stack = event.getItem().getItemStack();
        God god = getArtifact(stack);
        if (god == null) return;

        UUID currentOwner = owners.get(god);
        if (currentOwner != null && !currentOwner.equals(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        God other = ownedGod(player.getUniqueId());
        if (other != null && other != god) {
            event.setCancelled(true);
            player.sendMessage(PREFIX + "§cYou can only possess one God Artifact.");
            return;
        }

        boolean newOwner = currentOwner == null;
        owners.put(god, player.getUniqueId());
        saveRegistry();
        if (newOwner) {
            Bukkit.broadcastMessage(PREFIX + "§6" + player.getName() + " §7has claimed the power of §6" + god.displayName + "§7!");
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1.1f);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (getArtifact(event.getItemDrop().getItemStack()) != null) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(PREFIX + "§cYou cannot drop your Divine Artifact while alive.");
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AltarHolder) return;
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        boolean currentArtifact = getArtifact(current) != null;
        boolean cursorArtifact = getArtifact(cursor) != null;

        if (event.isShiftClick() && currentArtifact) {
            event.setCancelled(true);
            return;
        }
        if (event.getClickedInventory() != null && event.getClickedInventory() != event.getView().getBottomInventory()
                && (currentArtifact || cursorArtifact)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AltarHolder) return;
        if (getArtifact(event.getOldCursor()) != null) {
            for (int rawSlot : event.getRawSlots()) {
                if (rawSlot < event.getView().getTopInventory().getSize()) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    private void useUltimate(Player player, God god) {
        long now = System.currentTimeMillis();
        long cooldown = getConfig().getLong("ultimate-cooldown", 180) * 1000L;
        long readyAt = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (now < readyAt) {
            long seconds = (readyAt - now + 999) / 1000;
            player.sendMessage(PREFIX + "§cYour ultimate is recharging for " + seconds + "s.");
            return;
        }

        executeUltimate(player, god);
        cooldowns.put(player.getUniqueId(), now + cooldown);
        player.sendMessage(PREFIX + "§6" + god.ultimateName + " §7activated!");
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.8f, 1.1f);
    }

    private List<Player> nearbyOpponents(Player source, double radius) {
        return source.getNearbyEntities(radius, radius, radius).stream()
                .filter(entity -> entity instanceof Player)
                .map(entity -> (Player) entity)
                .filter(player -> !player.getUniqueId().equals(source.getUniqueId()))
                .filter(player -> player.getGameMode() != GameMode.SPECTATOR)
                .collect(Collectors.toList());
    }

    private void executeUltimate(Player player, God god) {
        double radius = getConfig().getDouble("ultimate-radius", 7.0);
        switch (god) {
            case SOLARIS -> {
                for (Player target : nearbyOpponents(player, radius)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 100, 0, true, true, true));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 0, true, true, true));
                    target.damage(2.0, player);
                }
                player.getWorld().spawnParticle(Particle.END_ROD, player.getLocation(), 45, 2, 1, 2, 0.08);
            }
            case ABYSS -> {
                Location origin = player.getLocation();
                Vector direction = origin.getDirection().normalize();
                Location destination = origin.clone().add(direction.multiply(6));
                if (destination.getBlock().isPassable() && destination.clone().add(0, 1, 0).getBlock().isPassable()) {
                    player.teleport(destination);
                    player.getWorld().spawnParticle(Particle.PORTAL, origin, 45, 0.5, 0.8, 0.5, 0.3);
                } else {
                    player.sendMessage(PREFIX + "§cThere is not enough room to Void Shift.");
                }
            }
            case VERDANT -> {
                player.setHealth(Math.min(player.getAttribute(Attribute.MAX_HEALTH).getValue(), player.getHealth() + 6));
                player.removePotionEffect(PotionEffectType.POISON);
                player.removePotionEffect(PotionEffectType.WITHER);
                player.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, player.getLocation(), 35, 1.2, 1, 1, 0.2);
            }
            case TIDAL -> {
                for (Player target : nearbyOpponents(player, radius)) {
                    Vector push = target.getLocation().toVector().subtract(player.getLocation().toVector()).normalize().multiply(1.6);
                    push.setY(0.55);
                    target.setVelocity(push);
                }
                player.getWorld().spawnParticle(Particle.SPLASH, player.getLocation(), 65, 2, 0.5, 2, 0.2);
            }
            case AEGIS -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100, 3, true, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 160, 1, true, true, true));
                player.getWorld().spawnParticle(Particle.WAX_ON, player.getLocation(), 45, 1.3, 1, 1, 0.1);
            }
            case TEMPEST -> {
                for (Player target : nearbyOpponents(player, radius)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 35, 0, true, true, true));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 70, 0, true, true, true));
                }
                player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation(), 55, 2, 1, 2, 0.2);
            }
            case FORGE -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 240, 2, true, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 160, 0, true, true, true));
                player.getWorld().spawnParticle(Particle.FLAME, player.getLocation(), 45, 1, 1, 1, 0.08);
            }
            case ORACLE -> {
                for (Player target : nearbyOpponents(player, radius * 2)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 160, 0, true, true, true));
                }
                player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 240, 0, true, false, true));
                player.getWorld().spawnParticle(Particle.ENCHANT, player.getLocation(), 55, 2, 1, 2, 1);
            }
            case FROST -> {
                for (Player target : nearbyOpponents(player, radius)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 1, true, true, true));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 100, 0, true, true, true));
                }
                player.getWorld().spawnParticle(Particle.SNOWFLAKE, player.getLocation(), 65, 2, 1, 2, 0.1);
            }
            case PHOENIX -> {
                player.setHealth(Math.min(player.getAttribute(Attribute.MAX_HEALTH).getValue(), player.getHealth() + 8));
                player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 200, 0, true, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 120, 1, true, true, true));
                player.getWorld().spawnParticle(Particle.FLAME, player.getLocation(), 55, 1, 1.2, 1, 0.1);
                player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation(), 20, 0.6, 0.8, 0.6, 0.1);
            }
            case UNTITLED -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 240, 2, true, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 160, 1, true, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 200, 1, true, true, true));
                player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 200, 2, true, true, true));
                for (Player target : nearbyOpponents(player, radius + 2)) {
                    target.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 160, 0, true, true, true));
                    target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 0, true, true, true));
                }
                player.getWorld().spawnParticle(Particle.DRAGON_BREATH, player.getLocation().add(0, 1, 0), 100, 2, 1, 2, 0.12);
                player.getWorld().spawnParticle(Particle.PORTAL, player.getLocation(), 120, 2, 1, 2, 0.5);
                player.getWorld().playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f, 1.4f);
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sender.sendMessage("§8§m---------------- GODBOUND ----------------");
            sender.sendMessage("§6/godbound gods §7- View the ten Gods");
            sender.sendMessage("§6/godbound info §7- View your current God");
            sender.sendMessage("§6/godbound altar §7- Give yourself a Divine Altar (admin)");
            sender.sendMessage("§6/godbound give <player> <item> [amount] §7- Give ingredients/artifacts (admin)");
            sender.sendMessage("§6/godbound reset <god> §7- Reset an artifact's registry (admin)");
            sender.sendMessage("§6/godbound resetcooldown <player> §7- Reset an ultimate cooldown (admin)");
            sender.sendMessage("§6/godbound reload §7- Reload configuration (admin)");
            sender.sendMessage("§8§m------------------------------------------");
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "gods" -> {
                sender.sendMessage("§6§lGODBOUND — THE TEN");
                for (God god : God.values()) {
                    UUID owner = owners.get(god);
                    String ownerName = owner == null ? "§aUnclaimed" : "§f" + (Bukkit.getOfflinePlayer(owner).getName() == null ? "Unknown" : Bukkit.getOfflinePlayer(owner).getName());
                    sender.sendMessage("§6" + god.displayName + " §8| §7" + god.passiveDescription + " §8| " + ownerName);
                }
                return true;
            }
            case "info" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("This command can only be used by a player.");
                    return true;
                }
                God god = ownedGod(player.getUniqueId());
                if (god == null) player.sendMessage(PREFIX + "§7You are not currently a God.");
                else {
                    player.sendMessage(PREFIX + "§6You are " + god.displayName + "§7.");
                    player.sendMessage("§7Passive: §f" + god.passiveDescription);
                    player.sendMessage("§7Ultimate: §f" + god.ultimateName + " §8(right-click your artifact)");
                }
                return true;
            }
            case "altar" -> {
                if (!sender.hasPermission("godbound.admin")) return noPermission(sender);
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("Only players can receive and place an altar.");
                    return true;
                }
                player.getInventory().addItem(altarItem()).values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
                player.sendMessage(PREFIX + "§6You received a Divine Altar.");
                return true;
            }
            case "give" -> {
                if (!sender.hasPermission("godbound.admin")) return noPermission(sender);
                if (args.length < 3) {
                    sender.sendMessage("§cUsage: /godbound give <player> <essence|relic_id|god_id> [amount]");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage("§cThat player must be online.");
                    return true;
                }
                int amount = 1;
                if (args.length >= 4) {
                    try { amount = Math.max(1, Math.min(64, Integer.parseInt(args[3]))); }
                    catch (NumberFormatException ignored) { sender.sendMessage("§cAmount must be a number."); return true; }
                }
                String id = args[2].toLowerCase(Locale.ROOT);
                ItemStack give;
                if (id.equals("essence")) give = essenceItem(amount);
                else {
                    God god = God.fromId(id);
                    if (god != null) {
                        if (ownedGod(target.getUniqueId()) != null && !Objects.equals(owners.get(god), target.getUniqueId())) {
                            sender.sendMessage("§cThat player already owns a different God.");
                            return true;
                        }
                        created.add(god);
                        owners.put(god, target.getUniqueId());
                        give = artifactItem(god);
                        give.setAmount(1);
                        saveRegistry();
                    } else {
                        god = God.fromRelicId(id);
                        if (god == null) {
                            sender.sendMessage("§cUnknown item ID. Use /godbound gods for God IDs.");
                            return true;
                        }
                        give = relicItem(god, amount);
                    }
                }
                target.getInventory().addItem(give).values().forEach(left -> target.getWorld().dropItemNaturally(target.getLocation(), left));
                sender.sendMessage(PREFIX + "§aGave " + id + " to " + target.getName() + ".");
                return true;
            }
            case "reset" -> {
                if (!sender.hasPermission("godbound.admin")) return noPermission(sender);
                if (args.length < 2) {
                    sender.sendMessage("§cUsage: /godbound reset <god_id>");
                    return true;
                }
                God god = God.fromId(args[1]);
                if (god == null) {
                    sender.sendMessage("§cUnknown God ID.");
                    return true;
                }
                UUID oldOwner = owners.remove(god);
                if (oldOwner != null) {
                    Player old = Bukkit.getPlayer(oldOwner);
                    if (old != null) removeGodEffects(old, god);
                }
                created.remove(god);
                saveRegistry();
                sender.sendMessage(PREFIX + "§eRegistry reset for " + god.displayName + ". Any existing dropped artifact must be removed manually.");
                return true;
            }
            case "resetcooldown" -> {
                if (!sender.hasPermission("godbound.admin")) return noPermission(sender);
                if (args.length < 2) { sender.sendMessage("§cUsage: /godbound resetcooldown <player>"); return true; }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) { sender.sendMessage("§cThat player must be online."); return true; }
                cooldowns.remove(target.getUniqueId());
                sender.sendMessage(PREFIX + "§aReset ultimate cooldown for " + target.getName() + ".");
                target.sendMessage(PREFIX + "§aYour ultimate is ready again.");
                return true;
            }
            case "reload" -> {
                if (!sender.hasPermission("godbound.admin")) return noPermission(sender);
                reloadConfig();
                sender.sendMessage(PREFIX + "§aConfiguration reloaded.");
                return true;
            }
            default -> {
                sender.sendMessage(PREFIX + "§cUnknown subcommand. Use /godbound help.");
                return true;
            }
        }
    }

    private boolean noPermission(CommandSender sender) {
        sender.sendMessage(PREFIX + "§cYou do not have permission.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("help", "gods", "info", "altar", "give", "reset", "resetcooldown", "reload");
        if (args.length == 2 && (args[0].equalsIgnoreCase("give"))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            List<String> values = new ArrayList<>(List.of("essence"));
            for (God god : God.values()) {
                values.add(god.id());
                values.add(god.relicId);
            }
            return values;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("reset")) {
            return Arrays.stream(God.values()).map(God::id).toList();
        }
        return Collections.emptyList();
    }

    private static final class AltarHolder implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private enum God {
        SOLARIS("solaris", "Solaris", "Strength I", "SUNFALL", Material.SUNFLOWER, Material.GOLD_INGOT, "Sun Fragment",
                "A burst of sunlight reveals, slows and damages nearby opponents."),
        ABYSS("abyss", "Abyss", "Speed I", "VOID SHIFT", Material.ENDER_EYE, Material.ENDER_PEARL, "Void Fragment",
                "Blink a short distance in the direction you are facing."),
        VERDANT("verdant", "Verdant", "Regeneration I", "OVERGROWTH", Material.MOSS_BLOCK, Material.MOSS_BLOCK, "Nature Fragment",
                "Restore health and cleanse poison and wither."),
        TIDAL("tidal", "Tidal", "Water breathing and swim speed", "TSUNAMI", Material.HEART_OF_THE_SEA, Material.PRISMARINE_SHARD, "Ocean Fragment",
                "Release a wave that pushes nearby opponents away."),
        AEGIS("aegis", "Aegis", "Resistance I", "SANCTUARY", Material.SHIELD, Material.IRON_BLOCK, "Guardian Fragment",
                "Gain a short, powerful defensive window."),
        TEMPEST("tempest", "Tempest", "Jump Boost II", "STORMCALL", Material.LIGHTNING_ROD, Material.PHANTOM_MEMBRANE, "Storm Fragment",
                "Lift nearby opponents briefly into the air."),
        FORGE("forge", "Forge", "Haste II", "OVERDRIVE", Material.ANVIL, Material.COPPER_INGOT, "Forge Fragment",
                "Temporarily gain stronger haste and fire resistance."),
        ORACLE("oracle", "Oracle", "Night Vision", "TRUE SIGHT", Material.AMETHYST_CLUSTER, Material.ECHO_SHARD, "Oracle Fragment",
                "Reveal nearby opponents with glowing outlines."),
        FROST("frost", "Frost", "Fire Resistance", "FROST NOVA", Material.BLUE_ICE, Material.PACKED_ICE, "Frost Fragment",
                "Slow nearby opponents and hinder their mining."),
        PHOENIX("phoenix", "Phoenix", "Absorption I", "REBIRTH", Material.TOTEM_OF_UNDYING, Material.BLAZE_POWDER, "Phoenix Fragment",
                "Restore health and gain temporary fire resistance and absorption."),
        UNTITLED("untitled", "UNTITLED", "20 Hearts, Strength II, Speed II and Resistance I", "WORLD END", Material.NETHERITE_SWORD, Material.NETHER_STAR, "Untitled Fragment",
                "Unleash a short power surge: Strength III, Resistance II, Speed II, absorption and reveal nearby rivals.");

        private final String id;
        private final String displayName;
        private final String passiveDescription;
        private final String ultimateName;
        private final Material material;
        private final Material relicMaterial;
        private final String relicName;
        private final String ultimateDescription;
        private final String relicId;

        God(String id, String displayName, String passiveDescription, String ultimateName,
            Material material, Material relicMaterial, String relicName, String ultimateDescription) {
            this.id = id;
            this.displayName = displayName;
            this.passiveDescription = passiveDescription;
            this.ultimateName = ultimateName;
            this.material = material;
            this.relicMaterial = relicMaterial;
            this.relicName = relicName;
            this.ultimateDescription = ultimateDescription;
            this.relicId = id + "_fragment";
        }

        String id() { return id; }
        static God fromId(String id) {
            for (God god : values()) if (god.id.equalsIgnoreCase(id)) return god;
            return null;
        }
        static God fromRelicId(String id) {
            for (God god : values()) if (god.relicId.equalsIgnoreCase(id)) return god;
            return null;
        }
    }
}
