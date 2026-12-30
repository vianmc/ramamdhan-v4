package id.ramadhan.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.Duration;
import java.util.*;

public class RamadhanSurvival extends JavaPlugin implements Listener {

    public enum Phase {
        SAHUR,          // Pagi hari setelah bangun tidur (ticks 0-2500)
        PUASA,          // Mulai puasa (ticks 2500-11000)
        TENGAH_HARI,    // Tengah hari: bisa pilih /mokel (ticks 5000-8000)
        BUKA,           // Sore hari: sudah bisa buka puasa (ticks 11000-13500)
        MALAM           // Malam: waktu Sholat Tarawih (/tarawih) (ticks 13500-24000)
    }

    private static final int SAHUR_FOOD_TARGET = 5;
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
    private static final Component HUD_TITLE = LEGACY.deserialize("§6§lHUD RAMADHAN & DOMPET");
    private static final Component DONATION_CHEST_TITLE = LEGACY.deserialize("§a§lKOTAK SUMBANGAN (TARUH ROTI)");

    private int hari = 1;
    private Phase currentPhase = Phase.MALAM;
    private String lastPhaseKey = "";

    private final Map<UUID, String> statusPuasa = new HashMap<>();
    private final Map<UUID, Integer> sahurMakanCount = new HashMap<>();
    private final Map<UUID, Boolean> sudahSholat = new HashMap<>();
    private final Map<UUID, Boolean> sudahTarawih = new HashMap<>();
    private final Map<UUID, Integer> pahala = new HashMap<>();
    private final Map<UUID, Long> uang = new HashMap<>();
    private final Map<UUID, Integer> streak = new HashMap<>();
    private final Map<UUID, String> questAktif = new HashMap<>();
    private final Map<UUID, Integer> questProgress = new HashMap<>();
    private final Map<UUID, Integer> questTarget = new HashMap<>();
    private final Set<UUID> sedangSholat = new HashSet<>();
    private final Set<UUID> notifMokelTerkirim = new HashSet<>();
    private final Set<String> kotakSumbanganLocs = new HashSet<>();

    private final Random random = new Random();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadDonationChests();
        getServer().getPluginManager().registerEvents(this, this);
        startClockTask();
        getLogger().info("RamadhanSurvival v26.4.3 aktif! (Fitur Tarawih siap)");
    }

    private void loadDonationChests() {
        List<String> list = getConfig().getStringList("donation-chests");
        kotakSumbanganLocs.addAll(list);
    }

    private void saveDonationChests() {
        getConfig().set("donation-chests", new ArrayList<>(kotakSumbanganLocs));
        saveConfig();
    }

    private String locKey(Location loc) {
        World w = loc.getWorld();
        String wName = (w != null) ? w.getName() : "world";
        return wName + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }

    private void startClockTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (getServer().getWorlds().isEmpty()) return;
                World world = getServer().getWorlds().get(0);
                long time = world.getTime() % 24000L;

                if (time >= 0 && time < 2500) {
                    currentPhase = Phase.SAHUR;
                } else if (time >= 5000 && time < 8000) {
                    currentPhase = Phase.TENGAH_HARI;
                } else if (time >= 11000 && time < 13500) {
                    currentPhase = Phase.BUKA;
                } else if (time >= 2500 && time < 11000) {
                    currentPhase = Phase.PUASA;
                } else {
                    currentPhase = Phase.MALAM;
                }

                String key = hari + "_" + currentPhase.name();
                if (!key.equals(lastPhaseKey)) {
                    lastPhaseKey = key;
                    onPhaseChange(currentPhase);
                }

                for (Player p : Bukkit.getOnlinePlayers()) {
                    UUID u = p.getUniqueId();
                    String st = statusPuasa.getOrDefault(u, "BEBAS");
                    int ph = pahala.getOrDefault(u, 0);
                    long coin = uang.getOrDefault(u, 0L);
                    String faseTxt = switch (currentPhase) {
                        case SAHUR -> "§bSAHUR (" + sahurMakanCount.getOrDefault(u, 0) + "/" + SAHUR_FOOD_TARGET + ")";
                        case PUASA -> "§ePUASA";
                        case TENGAH_HARI -> "§6TENGAH HARI (/mokel)";
                        case BUKA -> "§aBUKA PUASA";
                        case MALAM -> sudahTarawih.getOrDefault(u, false) ? "§dMALAM (Tarawih ✓)" : "§dMALAM (/tarawih)";
                    };
                    p.sendActionBar(LEGACY.deserialize(
                            "§6Hari " + hari + "/100 §8| " + faseTxt +
                            " §8| §fStatus: §e" + st +
                            " §8| §2Rp" + formatNumber(coin) +
                            " §8| §bPahala: " + ph
                    ));

                    if (currentPhase == Phase.TENGAH_HARI && "BERPUASA".equals(st) && p.getFoodLevel() <= 6) {
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 0, true, false));
                    }
                }
            }
        }.runTaskTimer(this, 20L, 20L);
    }

    private String formatNumber(long val) {
        return String.format(Locale.US, "%,d", val).replace(',', '.');
    }

    private void onPhaseChange(Phase phase) {
        switch (phase) {
            case SAHUR -> {
                notifMokelTerkirim.clear();
                Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §ePagi Hari! Waktunya §bSAHUR§e! Makan §a5 makanan §euntuk langsung masuk PUASA."));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    UUID u = p.getUniqueId();
                    sahurMakanCount.put(u, 0);
                    sudahSholat.put(u, false);
                    sudahTarawih.put(u, false);
                    statusPuasa.put(u, "SAHUR");
                    p.showTitle(Title.title(
                            Component.text("WAKTU SAHUR!", NamedTextColor.AQUA),
                            Component.text("Makan 5 makanan untuk mulai puasa!", NamedTextColor.WHITE),
                            Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(500))
                    ));
                    p.playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 1f, 1.2f);
                }
            }
            case PUASA -> {
                Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §bWaktu Sahur selesai! §fPuasa hari ke-" + hari + " dimulai."));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    UUID u = p.getUniqueId();
                    if ("SAHUR".equals(statusPuasa.get(u))) {
                        enterPuasa(p, sahurMakanCount.getOrDefault(u, 0) < SAHUR_FOOD_TARGET);
                    }
                }
            }
            case TENGAH_HARI -> {
                Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §6Tengah hari! Panas terik... Mau lanjut puasa atau ketik §c/mokel§6?"));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    UUID u = p.getUniqueId();
                    if ("BERPUASA".equals(statusPuasa.get(u)) && notifMokelTerkirim.add(u)) {
                        p.showTitle(Title.title(
                                Component.text("TENGAH HARI!", NamedTextColor.GOLD),
                                Component.text("Tahan lapar atau ketik /mokel untuk batal", NamedTextColor.YELLOW),
                                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(500))
                        ));
                    }
                }
            }
            case BUKA -> {
                Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §aSore hari tiba! Waktunya §eBUKA PUASA§a! Makan Kurma (Sweet Berries) untuk bonus."));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    UUID u = p.getUniqueId();
                    sudahSholat.put(u, false);
                    if ("BERPUASA".equals(statusPuasa.get(u))) {
                        statusPuasa.put(u, "BUKA");
                        streak.put(u, streak.getOrDefault(u, 0) + 1);
                        pahala.put(u, pahala.getOrDefault(u, 0) + 20);
                        uang.put(u, uang.getOrDefault(u, 0L) + 25000L);
                        p.showTitle(Title.title(
                                Component.text("SELAMAT BERBUKA!", NamedTextColor.GREEN),
                                Component.text("Streak: " + streak.get(u) + " Hari | +Rp25.000 & +20 Pahala", NamedTextColor.YELLOW),
                                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(500))
                        ));
                        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
                    } else {
                        statusPuasa.put(u, "BEBAS");
                    }
                }
                hari++;
            }
            case MALAM -> {
                Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §dMalam tiba! Waktunya §bSHOLAT TARAWIH§d! Berdiri di atas sajadah (carpet) lalu ketik §e/tarawih§d."));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    sudahTarawih.put(p.getUniqueId(), false);
                    p.showTitle(Title.title(
                            Component.text("WAKTU TARAWIH!", NamedTextColor.LIGHT_PURPLE),
                            Component.text("Berdiri di atas carpet lalu ketik /tarawih", NamedTextColor.WHITE),
                            Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(500))
                    ));
                    p.playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 0.9f, 0.9f);
                }
            }
        }
    }

    private void enterPuasa(Player p, boolean kurangSahur) {
        UUID u = p.getUniqueId();
        statusPuasa.put(u, "BERPUASA");
        sudahSholat.put(u, false);
        assignRandomQuest(p);
        p.showTitle(Title.title(
                Component.text("MASUK PUASA!", NamedTextColor.GOLD),
                Component.text("Makan diblokir paksa sampai BUKA!", NamedTextColor.RED),
                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(500))
        ));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 0.8f);
        if (kurangSahur) {
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §cSahur belum genap " + SAHUR_FOOD_TARGET + " makanan! Kamu kena efek Hunger ringan."));
            p.addPotionEffect(new PotionEffect(PotionEffectType.HUNGER, 20 * 60, 0));
        } else {
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aSahur " + SAHUR_FOOD_TARGET + " makanan tuntas! Kamu resmi masuk §ePUASA§a."));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        statusPuasa.putIfAbsent(u, "BEBAS");
        sahurMakanCount.putIfAbsent(u, 0);
        sudahSholat.putIfAbsent(u, false);
        sudahTarawih.putIfAbsent(u, false);
        pahala.putIfAbsent(u, 0);
        uang.putIfAbsent(u, 10000L);
        streak.putIfAbsent(u, 0);
        questAktif.putIfAbsent(u, "BELUM");
        questProgress.putIfAbsent(u, 0);
        questTarget.putIfAbsent(u, 0);
    }

    @EventHandler
    public void onBedLeave(PlayerBedLeaveEvent e) {
        World w = e.getPlayer().getWorld();
        long time = w.getTime() % 24000L;
        if (time >= 0 && time < 3000) {
            UUID u = e.getPlayer().getUniqueId();
            statusPuasa.put(u, "SAHUR");
            sahurMakanCount.put(u, 0);
            sudahTarawih.put(u, false);
            e.getPlayer().sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §bSelamat pagi! Bangun tidur langsung masuk §eSAHUR§b (makan 5 makanan untuk mulai puasa)."));
            e.getPlayer().playSound(e.getPlayer().getLocation(), Sound.BLOCK_BELL_USE, 1f, 1.3f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractFood(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (item == null || !item.getType().isEdible()) return;

        Player p = e.getPlayer();
        UUID u = p.getUniqueId();
        String st = statusPuasa.getOrDefault(u, "BEBAS");

        if ("BERPUASA".equals(st)) {
            if (currentPhase == Phase.TENGAH_HARI && p.isSneaking()) {
                return;
            }
            e.setCancelled(true);
            p.sendActionBar(LEGACY.deserialize("§c§lTERBLOKIR! Kamu sedang PUASA, tidak bisa makan!"));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        UUID u = p.getUniqueId();
        String st = statusPuasa.getOrDefault(u, "BEBAS");

        if ("SAHUR".equals(st)) {
            int count = sahurMakanCount.getOrDefault(u, 0) + 1;
            sahurMakanCount.put(u, count);
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aSahur ke-" + count + "/" + SAHUR_FOOD_TARGET + " tercatat!"));
            if (count >= SAHUR_FOOD_TARGET) {
                enterPuasa(p, false);
            }
            return;
        }

        if ("BUKA".equals(st)) {
            statusPuasa.put(u, "BEBAS");
            if (e.getItem().getType() == Material.SWEET_BERRIES) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 30, 1));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SATURATION, 20 * 10, 0));
                pahala.put(u, pahala.getOrDefault(u, 0) + 10);
                uang.put(u, uang.getOrDefault(u, 0L) + 5000L);
                p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aBerbuka dengan Kurma! §e+Regen II, +Rp5.000 & +10 Pahala"));
            } else {
                p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aAlhamdulillah, selamat berbuka puasa!"));
            }
            return;
        }

        if ("BERPUASA".equals(st)) {
            if (currentPhase == Phase.TENGAH_HARI && p.isSneaking()) {
                doMokel(p);
            } else {
                e.setCancelled(true);
                p.showTitle(Title.title(
                        Component.text("MAKAN DIBLOKIR!", NamedTextColor.RED),
                        Component.text("Sedang puasa! (Shift+Makan di tengah hari untuk /mokel)", NamedTextColor.YELLOW),
                        Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(2), Duration.ofMillis(300))
                ));
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFoodChange(FoodLevelChangeEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        String st = statusPuasa.getOrDefault(p.getUniqueId(), "BEBAS");
        if ("BERPUASA".equals(st) && e.getFoodLevel() > p.getFoodLevel()) {
            e.setCancelled(true);
        }
    }

    private void doMokel(Player p) {
        UUID u = p.getUniqueId();
        statusPuasa.put(u, "MOKEL");
        streak.put(u, 0);
        pahala.put(u, Math.max(0, pahala.getOrDefault(u, 0) - 10));
        uang.put(u, Math.max(0L, uang.getOrDefault(u, 0L) - 10000L));
        p.playSound(p.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.7f, 1f);
        p.showTitle(Title.title(
                Component.text("MOKEL!", NamedTextColor.RED),
                Component.text("Puasa batal! -Rp10.000 & -10 Pahala", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(400))
        ));
        Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §c" + p.getName() + " memilih MOKEL di tengah hari!"));
    }

    @EventHandler
    public void onChestInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b == null || !(b.getState() instanceof Chest chest)) return;
        if (!kotakSumbanganLocs.contains(locKey(b.getLocation()))) return;

        e.setCancelled(true);
        Inventory inv = Bukkit.createInventory(null, 27, DONATION_CHEST_TITLE);
        inv.setContents(chest.getInventory().getContents());
        e.getPlayer().openInventory(inv);
        e.getPlayer().sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aTaruh §fRoti (Bread) §ake Kotak Sumbangan lalu tutup chest untuk dapat Rp & Pahala!"));
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        if (!DONATION_CHEST_TITLE.equals(e.getView().title())) return;

        int breadCount = 0;
        for (ItemStack item : e.getInventory().getContents()) {
            if (item != null && item.getType() == Material.BREAD) {
                breadCount += item.getAmount();
            }
        }

        if (breadCount > 0) {
            for (int i = 0; i < e.getInventory().getSize(); i++) {
                ItemStack item = e.getInventory().getItem(i);
                if (item != null && item.getType() == Material.BREAD) {
                    e.getInventory().setItem(i, null);
                }
            }
            long rewardCoin = breadCount * 5000L;
            int rewardPahala = breadCount * 5;
            UUID u = p.getUniqueId();
            uang.put(u, uang.getOrDefault(u, 0L) + rewardCoin);
            pahala.put(u, pahala.getOrDefault(u, 0) + rewardPahala);

            if ("SEDEKAH_ROTI".equals(questAktif.get(u))) {
                int prog = questProgress.getOrDefault(u, 0) + breadCount;
                questProgress.put(u, prog);
                if (prog >= questTarget.getOrDefault(u, 5)) {
                    questAktif.put(u, "SELESAI");
                    uang.put(u, uang.getOrDefault(u, 0L) + 15000L);
                    pahala.put(u, pahala.getOrDefault(u, 0) + 25);
                    p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §a§lQUEST SEDEKAH ROTI TUNTAS! §e+Bonus Rp15.000 & +25 Pahala!"));
                }
            }

            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aKamu menyumbang §f" + breadCount + " Roti §ake Kotak Sumbangan! §e+Rp" + formatNumber(rewardCoin) + " & +" + rewardPahala + " Pahala"));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
        }
    }

    @EventHandler
    public void onHudClick(InventoryClickEvent e) {
        if (HUD_TITLE.equals(e.getView().title())) {
            e.setCancelled(true);
        }
    }

    private void openHudChest(Player p) {
        UUID u = p.getUniqueId();
        Inventory inv = Bukkit.createInventory(null, 27, HUD_TITLE);

        ItemStack glass = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta gm = glass.getItemMeta();
        if (gm != null) {
            gm.displayName(Component.text(" "));
            glass.setItemMeta(gm);
        }
        for (int i = 0; i < 27; i++) {
            inv.setItem(i, glass);
        }

        // Slot 10: Head Player + Status Puasa & Tarawih
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta rawMeta = head.getItemMeta();
        if (rawMeta instanceof SkullMeta sm) {
            try {
                sm.setOwningPlayer(p);
            } catch (Throwable ignored) {
                // Fallback ke kepala polos jika profil tidak bisa di-resolve secara sinkron
            }
            String st = statusPuasa.getOrDefault(u, "BEBAS");
            String tarawihTxt = sudahTarawih.getOrDefault(u, false) ? "§aSudah ✓" : "§cBelum";
            sm.displayName(LEGACY.deserialize("§e§l" + p.getName() + " §8[" + st + "]"));
            sm.lore(List.of(
                    LEGACY.deserialize("§7Hari: §6" + hari + "/100"),
                    LEGACY.deserialize("§7Fase: §b" + currentPhase.name()),
                    LEGACY.deserialize("§7Sahur Makan: §a" + sahurMakanCount.getOrDefault(u, 0) + "/" + SAHUR_FOOD_TARGET),
                    LEGACY.deserialize("§7Tarawih Malam: " + tarawihTxt),
                    LEGACY.deserialize("§7Streak Puasa: §a" + streak.getOrDefault(u, 0) + " Hari")
            ));
            head.setItemMeta(sm);
        }
        inv.setItem(10, head);

        // Slot 13: HUD Mata Uang & Pahala
        ItemStack coinItem = new ItemStack(Material.GOLD_INGOT);
        ItemMeta cm = coinItem.getItemMeta();
        if (cm != null) {
            cm.displayName(LEGACY.deserialize("§2§lDOMPET RAMADHAN"));
            cm.lore(List.of(
                    LEGACY.deserialize("§7Saldo: §aRp" + formatNumber(uang.getOrDefault(u, 0L))),
                    LEGACY.deserialize("§7Pahala: §b" + pahala.getOrDefault(u, 0) + " pts")
            ));
            coinItem.setItemMeta(cm);
        }
        inv.setItem(13, coinItem);

        // Slot 16: Quest Aktif
        ItemStack questItem = new ItemStack(Material.BOOK);
        ItemMeta qm = questItem.getItemMeta();
        if (qm != null) {
            String q = questAktif.getOrDefault(u, "BELUM");
            qm.displayName(LEGACY.deserialize("§6§lQUEST AKTIF: §f" + q));
            qm.lore(List.of(
                    LEGACY.deserialize("§7Progress: §e" + questProgress.getOrDefault(u, 0) + "/" + questTarget.getOrDefault(u, 0)),
                    LEGACY.deserialize("§7Gunakan: §f/quest, /sedekah, /takjil, /tarawih")
            ));
            questItem.setItemMeta(qm);
        }
        inv.setItem(16, questItem);

        p.openInventory(inv);
    }

    private void assignRandomQuest(Player p) {
        UUID u = p.getUniqueId();
        questProgress.put(u, 0);
        int r = random.nextInt(4);
        if (r == 0) {
            questAktif.put(u, "SEDEKAH_ROTI");
            questTarget.put(u, 5);
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §e[QUEST] Sedekah: Taruh §f5 Roti §ake Kotak Sumbangan!"));
        } else if (r == 1) {
            questAktif.put(u, "TAKJIL");
            questTarget.put(u, 1);
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §e[QUEST] Bagikan Takjil: Ketik §f/takjil §f(butuh 3 Sweet Berries)!"));
        } else if (r == 2) {
            questAktif.put(u, "TARAWIH");
            questTarget.put(u, 1);
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §e[QUEST] Sholat Tarawih: Ketik §f/tarawih §fdi malam hari di atas Sajadah!"));
        } else {
            questAktif.put(u, "MANCING");
            questTarget.put(u, 3);
            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §e[QUEST] Ngabuburit: Mancing §b3 Ikan§e!"));
        }
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player p = e.getPlayer();
        UUID u = p.getUniqueId();
        if ("MANCING".equals(questAktif.get(u))) {
            int prog = questProgress.getOrDefault(u, 0) + 1;
            questProgress.put(u, prog);
            if (prog >= questTarget.getOrDefault(u, 3)) {
                questAktif.put(u, "SELESAI");
                pahala.put(u, pahala.getOrDefault(u, 0) + 25);
                uang.put(u, uang.getOrDefault(u, 0L) + 15000L);
                p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aQuest Mancing selesai! +Rp15.000 & +25 Pahala"));
            }
        }
    }

    private void runTarawih(Player p) {
        UUID u = p.getUniqueId();
        if (sedangSholat.contains(u)) {
            p.sendMessage(LEGACY.deserialize("§cKamu sedang melaksanakan sholat!"));
            return;
        }
        if (currentPhase != Phase.MALAM) {
            p.sendMessage(LEGACY.deserialize("§6§l[TARAWIH] §cSholat Tarawih hanya bisa dilakukan di §dMalam Hari§c! (Admin bisa pakai /ramadhanset malam)"));
            return;
        }
        if (sudahTarawih.getOrDefault(u, false)) {
            p.sendMessage(LEGACY.deserialize("§6§l[TARAWIH] §aKamu sudah melaksanakan Tarawih malam ini."));
            return;
        }
        Block b = p.getLocation().getBlock();
        if (!b.getType().name().contains("CARPET")) {
            p.sendMessage(LEGACY.deserialize("§6§l[TARAWIH] §cBerdirilah di atas §eSajadah (Carpet) §cuntuk /tarawih!"));
            return;
        }

        sedangSholat.add(u);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 20 * 14, 10, false, false));
        p.showTitle(Title.title(
                Component.text("SHOLAT TARAWIH", NamedTextColor.LIGHT_PURPLE),
                Component.text("Allahu Akbar! Niat sholat Tarawih...", NamedTextColor.WHITE),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(2), Duration.ofMillis(300))
        ));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.0f);

        new BukkitRunnable() {
            int step = 0;
            @Override
            public void run() {
                if (!p.isOnline()) {
                    sedangSholat.remove(u);
                    cancel();
                    return;
                }
                step++;
                switch (step) {
                    case 1 -> {
                        p.setSneaking(true);
                        p.sendActionBar(LEGACY.deserialize("§d[Tarawih] §eRakaat 1 — Rukuk & Sujud..."));
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.1f);
                    }
                    case 2 -> {
                        p.setSneaking(false);
                        p.sendActionBar(LEGACY.deserialize("§d[Tarawih] §bRakaat 2 — Berdiri & Takbir..."));
                    }
                    case 3 -> {
                        p.setSneaking(true);
                        p.sendActionBar(LEGACY.deserialize("§d[Tarawih] §eRakaat 2 — Rukuk & Sujud..."));
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.2f);
                    }
                    case 4 -> {
                        p.setSneaking(false);
                        p.sendActionBar(LEGACY.deserialize("§d[Tarawih] §aTahiyat Akhir & Salam..."));
                    }
                    default -> {
                        sedangSholat.remove(u);
                        sudahTarawih.put(u, true);
                        int bonusPahala = 40;
                        long bonusUang = 30000L;
                        pahala.put(u, pahala.getOrDefault(u, 0) + bonusPahala);
                        uang.put(u, uang.getOrDefault(u, 0L) + bonusUang);
                        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 15, 0));
                        p.addPotionEffect(new PotionEffect(PotionEffectType.SATURATION, 20 * 10, 0));
                        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
                        p.showTitle(Title.title(
                                Component.text("TARAWIH SELESAI!", NamedTextColor.GREEN),
                                Component.text("+Rp30.000 | +40 Pahala | Barokah!", NamedTextColor.YELLOW),
                                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))
                        ));
                        Bukkit.broadcast(LEGACY.deserialize("§6§l[RAMADHAN] §d" + p.getName() + " §atelah menyelesaikan §dSholat Tarawih §amalam ini! (+40 Pahala)"));
                        if ("TARAWIH".equals(questAktif.get(u))) {
                            questAktif.put(u, "SELESAI");
                            uang.put(u, uang.getOrDefault(u, 0L) + 15000L);
                            pahala.put(u, pahala.getOrDefault(u, 0) + 20);
                            p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §a§lQUEST TARAWIH TUNTAS! §e+Bonus Rp15.000 & +20 Pahala!"));
                        }
                        cancel();
                    }
                }
            }
        }.runTaskTimer(this, 50L, 50L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Command ini hanya untuk pemain.");
            return true;
        }
        UUID u = p.getUniqueId();
        switch (cmd.getName().toLowerCase()) {
            case "hud" -> openHudChest(p);
            case "dompet" -> p.sendMessage(LEGACY.deserialize("§6§l[DOMPET] §aRp" + formatNumber(uang.getOrDefault(u, 0L)) + " §8| §bPahala: " + pahala.getOrDefault(u, 0)));
            case "ramadhan" -> {
                String tarawihTxt = sudahTarawih.getOrDefault(u, false) ? "§aSudah ✓" : "§cBelum";
                p.sendMessage(LEGACY.deserialize("§8----------------------------"));
                p.sendMessage(LEGACY.deserialize("§6§lSTATUS 100 HARI RAMADHAN §7(v26.4.3)"));
                p.sendMessage(LEGACY.deserialize("§fHari ke-: §e" + hari + "/100 §8| §fFase: §b" + currentPhase.name()));
                p.sendMessage(LEGACY.deserialize("§fStatus: §e" + statusPuasa.getOrDefault(u, "BEBAS") + " §8| §fSahur: §a" + sahurMakanCount.getOrDefault(u, 0) + "/" + SAHUR_FOOD_TARGET));
                p.sendMessage(LEGACY.deserialize("§fTarawih: " + tarawihTxt + " §8| §fSaldo: §aRp" + formatNumber(uang.getOrDefault(u, 0L)) + " §8| §fPahala: §b" + pahala.getOrDefault(u, 0)));
                p.sendMessage(LEGACY.deserialize("§7Command: /hud | /quest | /sedekah | /takjil | /tarawih | /sholat | /mokel"));
                p.sendMessage(LEGACY.deserialize("§8----------------------------"));
            }
            case "setkotak" -> {
                if (!p.isOp()) return true;
                Block target = p.getTargetBlockExact(5);
                if (target == null || !(target.getState() instanceof Chest)) {
                    p.sendMessage(LEGACY.deserialize("§cArahkan crosshair ke Chest dalam jarak 5 blok lalu ketik /setkotak."));
                    return true;
                }
                kotakSumbanganLocs.add(locKey(target.getLocation()));
                saveDonationChests();
                p.sendMessage(LEGACY.deserialize("§aChest berhasil dijadikan §eKotak Sumbangan§a! (Taruh Roti di dalamnya)"));
            }
            case "sedekah" -> {
                ItemStack em = new ItemStack(Material.EMERALD, 3);
                if (p.getInventory().containsAtLeast(em, 3)) {
                    p.getInventory().removeItem(em);
                    uang.put(u, uang.getOrDefault(u, 0L) + 20000L);
                    pahala.put(u, pahala.getOrDefault(u, 0) + 25);
                    if ("SEDEKAH_ROTI".equals(questAktif.get(u))) questAktif.put(u, "SELESAI");
                    p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aSedekah 3 Emerald diterima! +Rp20.000 & +25 Pahala"));
                } else {
                    p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §eButuh 3 Emerald, atau taruh §fRoti §eke Kotak Sumbangan!"));
                }
            }
            case "takjil" -> {
                ItemStack berries = new ItemStack(Material.SWEET_BERRIES, 3);
                if (p.getInventory().containsAtLeast(berries, 3)) {
                    p.getInventory().removeItem(berries);
                    uang.put(u, uang.getOrDefault(u, 0L) + 18000L);
                    pahala.put(u, pahala.getOrDefault(u, 0) + 20);
                    if ("TAKJIL".equals(questAktif.get(u))) questAktif.put(u, "SELESAI");
                    p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §aTakjil dibagikan! +Rp18.000 & +20 Pahala"));
                } else {
                    p.sendMessage(LEGACY.deserialize("§6§l[RAMADHAN] §cButuh 3 Sweet Berries (Kurma) untuk /takjil."));
                }
            }
            case "tarawih", "teraweh" -> runTarawih(p);
            case "sholat" -> {
                if (sedangSholat.contains(u)) {
                    p.sendMessage(LEGACY.deserialize("§cKamu sedang sholat!"));
                    return true;
                }
                Block b = p.getLocation().getBlock();
                if (!b.getType().name().contains("CARPET")) {
                    p.sendMessage(LEGACY.deserialize("§cBerdirilah di atas Sajadah (Carpet) untuk sholat!"));
                    return true;
                }
                sedangSholat.add(u);
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 20 * 9, 10));
                p.showTitle(Title.title(Component.text("ALLAHU AKBAR", NamedTextColor.AQUA), Component.text("Melaksanakan sholat...", NamedTextColor.WHITE)));
                new BukkitRunnable() {
                    int step = 0;
                    @Override
                    public void run() {
                        step++;
                        if (step == 1) {
                            p.setSneaking(true);
                            p.sendActionBar(LEGACY.deserialize("§eRukuk..."));
                        } else if (step == 2) {
                            p.setSneaking(false);
                            p.sendActionBar(LEGACY.deserialize("§aTahiyat & Salam..."));
                        } else {
                            sedangSholat.remove(u);
                            sudahSholat.put(u, true);
                            pahala.put(u, pahala.getOrDefault(u, 0) + 20);
                            uang.put(u, uang.getOrDefault(u, 0L) + 12000L);
                            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.5f);
                            p.sendMessage(LEGACY.deserialize("§aSholat selesai! +Rp12.000 & +20 Pahala"));
                            cancel();
                        }
                    }
                }.runTaskTimer(this, 60L, 60L);
            }
            case "quest" -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("ambil")) {
                    assignRandomQuest(p);
                    return true;
                }
                p.sendMessage(LEGACY.deserialize("§6§l[QUEST] §fAktif: §e" + questAktif.getOrDefault(u, "BELUM") +
                        " §8(" + questProgress.getOrDefault(u, 0) + "/" + questTarget.getOrDefault(u, 0) + ")"));
                p.sendMessage(LEGACY.deserialize("§7Gunakan: /quest ambil | /sedekah | /takjil | /tarawih"));
            }
            case "mokel" -> {
                if (currentPhase != Phase.TENGAH_HARI) {
                    p.sendMessage(LEGACY.deserialize("§cPilihan /mokel hanya muncul di Tengah Hari!"));
                    return true;
                }
                if (!"BERPUASA".equals(statusPuasa.get(u))) {
                    p.sendMessage(LEGACY.deserialize("§7Kamu sedang tidak berpuasa."));
                    return true;
                }
                doMokel(p);
            }
            case "ramadhanset" -> {
                if (!p.isOp()) return true;
                if (args.length == 0) {
                    p.sendMessage(LEGACY.deserialize("§c/ramadhanset <sahur|puasa|tengahhari|buka|malam|hari|reset>"));
                    return true;
                }
                World w = p.getWorld();
                switch (args[0].toLowerCase()) {
                    case "sahur" -> w.setTime(100);
                    case "puasa" -> w.setTime(2600);
                    case "tengahhari" -> w.setTime(5200);
                    case "buka" -> w.setTime(11100);
                    case "malam" -> w.setTime(13600);
                    case "reset" -> {
                        lastPhaseKey = "";
                        p.sendMessage(LEGACY.deserialize("§aEvent fase direset."));
                    }
                    case "hari" -> {
                        if (args.length >= 2) {
                            hari = Integer.parseInt(args[1]);
                            p.sendMessage(LEGACY.deserialize("§aHari diset ke " + hari));
                        }
                    }
                }
            }
        }
        return true;
    }
}
