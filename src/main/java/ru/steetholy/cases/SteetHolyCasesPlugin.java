package ru.steetholy.cases;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.*;

public final class SteetHolyCasesPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private NamespacedKey itemCase, itemLuck, blockCase;
    private final Random random = new Random();
    private final Map<UUID, String> openedMenus = new HashMap<>();
    private final Map<UUID, String> openedCaseLocations = new HashMap<>();
    // Блокировка привязана к координатам конкретного блока кейса, а не ко всему типу кейса.
    private final Map<String, UUID> activeCaseLocks = new HashMap<>();
    private final Set<UUID> animatingPlayers = new HashSet<>();
    private static final String[] LUCK_IDS = {"normal", "luck5", "luck15", "luck30"};
    private static final int[] LUCK_VALUES = {0, 5, 15, 30};

    @Override public void onEnable() {
        saveDefaultConfig();
        itemCase = new NamespacedKey(this, "case_type");
        itemLuck = new NamespacedKey(this, "luck_level");
        blockCase = new NamespacedKey(this, "placed_case_type");
        Objects.requireNonNull(getCommand("steetholycases")).setExecutor(this);
        Objects.requireNonNull(getCommand("steetholycases")).setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("SteetHolyCases 2.0 включён.");
    }

    @Override public void onDisable() { openedMenus.clear(); openedCaseLocations.clear(); activeCaseLocks.clear(); animatingPlayers.clear(); }

    private String color(String s) { return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s); }
    private String prefix() { return color(getConfig().getString("messages.prefix", "&d✦ Кейсы &8» &r")); }
    private void msg(CommandSender s, String key) { s.sendMessage(prefix() + color(getConfig().getString("messages." + key, "&cСообщение не настроено: " + key))); }
    private String caseName(String id) { return color(getConfig().getString("cases." + id + ".display", id)); }
    private boolean validCase(String id) { return getConfig().isConfigurationSection("cases." + id); }

    private ItemStack caseItem(String id) {
        Material mat = Material.matchMaterial(getConfig().getString("cases." + id + ".block-item", "CHEST"));
        ItemStack item = new ItemStack(mat == null ? Material.CHEST : mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(color(getConfig().getString("items.case-name", "&d✦ Установочный блок кейса")) + " " + caseName(id));
        meta.setLore(List.of(color("&7Поставьте блок, чтобы создать кейс."), color("&7Тип: " + caseName(id)), color("&8SteetHolyCases")));
        meta.getPersistentDataContainer().set(itemCase, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack keyItem(String id, int luck) {
        Material mat = Material.matchMaterial(getConfig().getString("keys.material", "TRIPWIRE_HOOK"));
        ItemStack item = new ItemStack(mat == null ? Material.TRIPWIRE_HOOK : mat);
        ItemMeta meta = item.getItemMeta();
        String luckName = luck == 0 ? "Обычный" : "Удача +" + luck + "%";
        meta.setDisplayName(color("&d✧ Ключ &f» " + caseName(id) + " &8[" + luckName + "]"));
        meta.setLore(List.of(color("&7Открывает соответствующий кейс."), color("&7Уровень удачи: &f" + luck + "%"), color("&8✦ SteetHolyCases")));
        meta.getPersistentDataContainer().set(itemCase, PersistentDataType.STRING, id);
        meta.getPersistentDataContainer().set(itemLuck, PersistentDataType.INTEGER, luck);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        if (!(b.getState() instanceof TileState tile)) return;
        String id = tile.getPersistentDataContainer().get(blockCase, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        if (!e.getPlayer().hasPermission("steetholycases.open")) { msg(e.getPlayer(), "no-permission"); return; }
        openKeyMenu(e.getPlayer(), id, locationKey(b.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        ItemStack hand = e.getItemInHand();
        if (!hand.hasItemMeta()) return;
        String id = hand.getItemMeta().getPersistentDataContainer().get(itemCase, PersistentDataType.STRING);
        if (id == null || !validCase(id)) return;
        Block b = e.getBlockPlaced();
        if (!(b.getState() instanceof TileState tile)) { e.setCancelled(true); e.getPlayer().sendMessage(prefix()+color("&cДля кейсов нужен блок-сундук.")); return; }
        tile.getPersistentDataContainer().set(blockCase, PersistentDataType.STRING, id);
        tile.update(true, false);
        e.getPlayer().sendMessage(prefix()+color("&aКейс " + caseName(id) + " &aустановлен."));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!(e.getBlock().getState() instanceof TileState tile)) return;
        String id = tile.getPersistentDataContainer().get(blockCase, PersistentDataType.STRING);
        if (id == null) return;
        if (!e.getPlayer().hasPermission("steetholycases.admin")) { e.setCancelled(true); msg(e.getPlayer(), "admin-break-only"); return; }
        e.setDropItems(false);
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation(), caseItem(id));
        e.getPlayer().sendMessage(prefix()+color("&eКейс удалён."));
    }

    private String locationKey(Location location) {
        return location.getWorld().getUID() + ":" + location.getBlockX() + ":" + location.getBlockY() + ":" + location.getBlockZ();
    }

    private void openKeyMenu(Player p, String id, String caseLocation) {
        Inventory inv = Bukkit.createInventory(null, 27, color("&d✦ " + ChatColor.stripColor(caseName(id)) + " &8| &fВыбор ключа"));
        int[] slots = {10, 12, 14, 16};
        for (int i=0;i<4;i++) {
            int luck = LUCK_VALUES[i];
            ItemStack icon = keyItem(id, luck);
            ItemMeta meta = icon.getItemMeta();
            int count = countKeys(p, id, luck);
            List<String> lore = new ArrayList<>(meta.getLore());
            lore.add(color("")); lore.add(color("&7У вас: &f" + count)); lore.add(color(count > 0 ? "&aНажмите, чтобы открыть" : "&cНет такого ключа"));
            meta.setLore(lore); icon.setItemMeta(meta); inv.setItem(slots[i], icon);
        }
        ItemStack info = new ItemStack(Material.PAPER); ItemMeta im=info.getItemMeta(); im.setDisplayName(color("&f✧ &d"+ChatColor.stripColor(caseName(id))));
        im.setLore(List.of(color("&7Удача повышает вес редких наград."), color("&7Она не гарантирует окупаемость."))); info.setItemMeta(im); inv.setItem(4,info);
        p.openInventory(inv); openedMenus.put(p.getUniqueId(), id); openedCaseLocations.put(p.getUniqueId(), caseLocation);
    }

    @EventHandler public void onMenuClick(org.bukkit.event.inventory.InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (animatingPlayers.contains(p.getUniqueId())) { e.setCancelled(true); return; }
        String id = openedMenus.get(p.getUniqueId());
        if (id == null) return;
        e.setCancelled(true);
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
        int slot=e.getRawSlot(); int[] slots={10,12,14,16};
        for(int i=0;i<4;i++) if(slot==slots[i]) {
            int luck=LUCK_VALUES[i];
            if(countKeys(p,id,luck)<1){p.sendMessage(prefix()+color("&cУ вас нет подходящего ключа."));return;}
            if(!hasActivePrizes(id)){p.sendMessage(prefix()+color("&cНаграды этого кейса ещё не настроены. Ключ не потрачен."));return;}
            String caseLocation=openedCaseLocations.get(p.getUniqueId());
            if(caseLocation==null){p.sendMessage(prefix()+color("&cНе удалось определить блок кейса. Откройте меню заново."));return;}
            UUID currentOwner=activeCaseLocks.get(caseLocation);
            if(currentOwner!=null && !currentOwner.equals(p.getUniqueId())){p.sendMessage(prefix()+color("&cЭтот кейс уже открывает другой игрок. Подождите окончания открытия."));return;}
            if(currentOwner!=null){p.sendMessage(prefix()+color("&cВы уже открываете этот кейс."));return;}
            activeCaseLocks.put(caseLocation,p.getUniqueId());
            consumeKey(p,id,luck);
            p.closeInventory(); openedMenus.remove(p.getUniqueId()); openedCaseLocations.remove(p.getUniqueId());
            rollPrize(p,id,luck,caseLocation); return;
        }
    }
    @EventHandler public void onMenuDrag(org.bukkit.event.inventory.InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && animatingPlayers.contains(p.getUniqueId())) e.setCancelled(true);
    }
    @EventHandler public void onMenuClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) { openedMenus.remove(p.getUniqueId()); openedCaseLocations.remove(p.getUniqueId()); }
    }


    @EventHandler public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        UUID uuid=e.getPlayer().getUniqueId();
        String location=openedCaseLocations.remove(uuid);
        openedMenus.remove(uuid);
        animatingPlayers.remove(uuid);
        if(location!=null) activeCaseLocks.remove(location,uuid);
        else activeCaseLocks.entrySet().removeIf(entry -> entry.getValue().equals(uuid));
    }

    private int countKeys(Player p,String id,int luck){int n=0; for(ItemStack it:p.getInventory().getContents()) if(isKey(it,id,luck)) n+=it.getAmount(); return n;}
    private boolean isKey(ItemStack it,String id,int luck){if(it==null||!it.hasItemMeta())return false; var pdc=it.getItemMeta().getPersistentDataContainer(); return id.equals(pdc.get(itemCase,PersistentDataType.STRING)) && Objects.equals(luck,pdc.get(itemLuck,PersistentDataType.INTEGER));}
    private void consumeKey(Player p,String id,int luck){for(int i=0;i<p.getInventory().getSize();i++){ItemStack it=p.getInventory().getItem(i);if(isKey(it,id,luck)){if(it.getAmount()==1)p.getInventory().setItem(i,null);else it.setAmount(it.getAmount()-1);return;}}}

    private boolean hasActivePrizes(String id) {
        ConfigurationSection section=getConfig().getConfigurationSection("cases."+id+".prizes");
        if(section==null)return false;
        for(String key:section.getKeys(false)){
            ConfigurationSection ps=section.getConfigurationSection(key);
            if(ps!=null && ps.getBoolean("enabled",true) && ps.getDouble("weight",0)>0)return true;
        }
        return false;
    }

    private void rollPrize(Player p,String id,int luck,String caseLocation) {
        ConfigurationSection section=getConfig().getConfigurationSection("cases."+id+".prizes");
        if(section==null){activeCaseLocks.remove(caseLocation);p.sendMessage(prefix()+color("&cДля этого кейса пока не настроены награды."));return;}
        List<Prize> prizes=new ArrayList<>(); double total=0;
        for(String key:section.getKeys(false)){
            ConfigurationSection ps=section.getConfigurationSection(key); if(ps==null||!ps.getBoolean("enabled",true))continue;
            double weight=ps.getDouble("weight",0); if(weight<=0)continue;
            if(ps.getBoolean("rare",false)) weight*=getConfig().getDouble("luck-multipliers."+luck,1.0+luck/100.0);
            Material icon=Material.matchMaterial(ps.getString("icon", "CHEST"));
            String itemModel = ps.getString("item-model", "").trim();
            prizes.add(new Prize(key,ps.getString("display",key),weight,ps.getStringList("commands"),icon==null?Material.CHEST:icon,itemModel)); total+=weight;
        }
        if(prizes.isEmpty()||total<=0){activeCaseLocks.remove(caseLocation);p.sendMessage(prefix()+color("&cНаграды этого кейса ещё не настроены."));return;}
        double roll=random.nextDouble()*total; Prize chosen=prizes.get(prizes.size()-1);
        for(Prize prize:prizes){roll-=prize.weight;if(roll<=0){chosen=prize;break;}}
        // Награда определяется один раз до начала визуальной рулетки. Анимация не меняет шансы.
        startPrizeAnimation(p,id,prizes,chosen,caseLocation);
    }

    private void startPrizeAnimation(Player p, String caseId, List<Prize> prizes, Prize chosen, String caseLocation) {
        UUID uuid = p.getUniqueId();
        animatingPlayers.add(uuid);
        p.closeInventory();
        Inventory roulette = Bukkit.createInventory(null, 27,
                color("&d✦ &fОткрытие кейса &d✦"));
        ItemStack filler = new ItemStack(Material.PURPLE_STAINED_GLASS_PANE);
        ItemMeta fillerMeta = filler.getItemMeta();
        fillerMeta.setDisplayName(color("&8✦"));
        filler.setItemMeta(fillerMeta);
        for (int slot = 0; slot < 27; slot++) {
            if (slot < 9 || slot > 17) roulette.setItem(slot, filler);
        }
        ItemStack marker = new ItemStack(Material.YELLOW_STAINED_GLASS_PANE);
        ItemMeta markerMeta = marker.getItemMeta();
        markerMeta.setDisplayName(color("&6▼ &eВЫИГРЫШ &6▼"));
        marker.setItemMeta(markerMeta);
        roulette.setItem(4, marker);
        roulette.setItem(22, marker);
        p.openInventory(roulette);

        // Формируем ленту заранее. Выигрышный приз находится строго в центральной ячейке
        // на последнем шаге; визуальная прокрутка не участвует в расчёте шансов.
        final int steps = 40;
        List<Prize> strip = new ArrayList<>();
        for (int i = 0; i < steps + 9; i++) {
            if (i == steps + 4) strip.add(chosen);
            else strip.add(prizes.get(random.nextInt(prizes.size())));
        }

        new BukkitRunnable() {
            int step = 0;
            double clock = 0;
            @Override public void run() {
                if (!p.isOnline()) { finish(); return; }
                double progress = (double) step / steps;
                clock += 1.0;
                double interval = 1.0 + progress * progress * 5.0;
                if (clock < interval) return;
                clock = 0;

                for (int col = 0; col < 9; col++) {
                    Prize prize = strip.get(step + col);
                    ItemStack icon = prizeIcon(prize, col == 4);
                    ItemMeta meta = icon.getItemMeta();
                    meta.setLore(List.of(color(col == 4 ? "&d✦ Центральная награда" : "&7Возможная награда")));
                    icon.setItemMeta(meta);
                    roulette.setItem(9 + col, icon);
                }
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f,
                        (float) (0.75 + progress * 0.8));
                step++;
                if (step > steps) {
                    roulette.setItem(13, prizeIcon(chosen, true));
                    boolean noPrize = chosen.commands.isEmpty();
                    p.playSound(p.getLocation(), noPrize ? Sound.BLOCK_NOTE_BLOCK_BASS : Sound.UI_TOAST_CHALLENGE_COMPLETE,
                            0.9f, noPrize ? 0.65f : 1.0f);
                    if (noPrize) {
                        p.sendTitle(color("&7✦ НИЧЕГО ✦"), color("&8В этот раз без приза"), 5, 50, 15);
                        p.sendMessage(prefix() + color("&7Выпало: ничего."));
                    } else {
                        p.sendTitle(color("&d✦ ПОЗДРАВЛЯЕМ! ✦"),
                                color("&fВы выиграли: &d" + chosen.display), 5, 50, 15);
                        p.sendMessage(prefix() + color("&aВы выиграли &f" + chosen.display + "&a!"));
                        for (String cmd : chosen.commands)
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", p.getName()));
                        String announce = getConfig().getString("messages.broadcast", "&d✦ &f%player% &7выиграл &d%prize% &7в кейсе %case%!");
                        if (getConfig().getBoolean("messages.broadcast-enabled", true))
                            Bukkit.broadcastMessage(color(announce.replace("%player%", p.getName())
                                    .replace("%prize%", chosen.display)
                                    .replace("%case%", ChatColor.stripColor(caseName(caseId)))));
                    }
                    new BukkitRunnable() {
                        @Override public void run() { finish(); }
                    }.runTaskLater(SteetHolyCasesPlugin.this, 35L);
                    cancel();
                }
            }
            private void finish() {
                if (p.isOnline()) p.closeInventory();
                animatingPlayers.remove(uuid);
                activeCaseLocks.remove(caseLocation, uuid);
                cancel();
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    private ItemStack prizeIcon(Prize prize, boolean winner) {
        ItemStack icon = new ItemStack(prize.icon);
        ItemMeta meta = icon.getItemMeta();
        if (prize.itemModel != null && !prize.itemModel.isBlank()) {
            NamespacedKey modelKey = NamespacedKey.fromString(prize.itemModel);
            if (modelKey != null) meta.setItemModel(modelKey);
            else getLogger().warning("Некорректный item-model у награды " + prize.id + ": " + prize.itemModel);
        }
        meta.setDisplayName(color((winner ? "&d✦ &f" : "&f") + prize.display + (winner ? " &d✦" : "")));
        if (winner) meta.setLore(List.of(color("&aВыигрыш!")));
        icon.setItemMeta(meta);
        return icon;
    }
    private record Prize(String id,String display,double weight,List<String> commands,Material icon,String itemModel){}

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] a){
        if(a.length==0||a[0].equalsIgnoreCase("help")){sender.sendMessage(color("&d✦ &fSteetHolyCases &7— команды"));sender.sendMessage(color("&f/sc givecase <case> [player]"));sender.sendMessage(color("&f/sc givekey <case> <0|5|15|30> <amount> [player]"));sender.sendMessage(color("&f/sc reload"));return true;}
        if(a[0].equalsIgnoreCase("reload")){if(!sender.hasPermission("steetholycases.admin")){msg(sender,"no-permission");return true;}reloadConfig();msg(sender,"reload");return true;}
        if(!sender.hasPermission("steetholycases.admin")){msg(sender,"no-permission");return true;}
        if(a[0].equalsIgnoreCase("givecase")&&a.length>=2){String id=a[1].toLowerCase();if(!validCase(id)){sender.sendMessage(prefix()+color("&cНеизвестный кейс. Доступны: "+String.join(",",Objects.requireNonNull(getConfig().getConfigurationSection("cases")).getKeys(false))));return true;}Player target=a.length>=3?Bukkit.getPlayerExact(a[2]):(sender instanceof Player pl?pl:null);if(target==null){sender.sendMessage(prefix()+color("&cУкажите онлайн-игрока."));return true;}target.getInventory().addItem(caseItem(id));sender.sendMessage(prefix()+color("&aВыдан блок кейса &f"+caseName(id)+" &aигроку &f"+target.getName()));return true;}
        if(a[0].equalsIgnoreCase("givekey")&&a.length>=4){String id=a[1].toLowerCase();if(!validCase(id)){sender.sendMessage(prefix()+color("&cНеизвестный кейс."));return true;}int luck;try{luck=Integer.parseInt(a[2]);}catch(Exception ex){sender.sendMessage(prefix()+color("&cУровень удачи: 0, 5, 15 или 30."));return true;}if(Arrays.stream(LUCK_VALUES).noneMatch(v->v==luck)){sender.sendMessage(prefix()+color("&cУровень удачи: 0, 5, 15 или 30."));return true;}int amount;try{amount=Integer.parseInt(a[3]);if(amount<1||amount>2304)throw new NumberFormatException();}catch(Exception ex){sender.sendMessage(prefix()+color("&cКоличество должно быть от 1 до 2304."));return true;}Player target=a.length>=5?Bukkit.getPlayerExact(a[4]):(sender instanceof Player pl?pl:null);if(target==null){sender.sendMessage(prefix()+color("&cУкажите онлайн-игрока."));return true;}int left=amount;while(left>0){int part=Math.min(left,64);target.getInventory().addItem(makeStack(id,luck,part));left-=part;}sender.sendMessage(prefix()+color("&aВыдано ключей: &f"+amount+" &aигроку &f"+target.getName()));return true;}
        sender.sendMessage(color("&cНеверная команда. Используйте /sc help"));return true;
    }
    private ItemStack makeStack(String id,int luck,int amount){ItemStack i=keyItem(id,luck);i.setAmount(amount);return i;}
    @Override public List<String> onTabComplete(CommandSender s,Command c,String a,String[] args){if(args.length==1)return List.of("help","givecase","givekey","reload");if(args.length==2&&(args[0].equalsIgnoreCase("givecase")||args[0].equalsIgnoreCase("givekey")))return new ArrayList<>(Objects.requireNonNull(getConfig().getConfigurationSection("cases")).getKeys(false));if(args.length==3&&args[0].equalsIgnoreCase("givekey"))return List.of("0","5","15","30");return Collections.emptyList();}
}
