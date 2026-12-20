package ru.steetholy.cases;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.Vector3f;
import org.bukkit.entity.Entity;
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
    private final Map<UUID, List<Entity>> orbitDisplays = new HashMap<>();
    private final Map<String, Location> caseCenters = new HashMap<>();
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

    @Override public void onDisable() { openedMenus.clear(); openedCaseLocations.clear(); activeCaseLocks.clear(); animatingPlayers.clear();
        orbitDisplays.values().forEach(list -> list.forEach(Entity::remove)); orbitDisplays.clear(); }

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
        caseCenters.put(locationKey(b.getLocation()), b.getLocation().clone().add(0.5, 0.65, 0.5));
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
        List<Entity> displays=orbitDisplays.remove(uuid); if(displays!=null) displays.forEach(Entity::remove);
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
            prizes.add(new Prize(key,ps.getString("display",key),weight,ps.getStringList("commands"),icon==null?Material.CHEST:icon)); total+=weight;
        }
        if(prizes.isEmpty()||total<=0){activeCaseLocks.remove(caseLocation);p.sendMessage(prefix()+color("&cНаграды этого кейса ещё не настроены."));return;}
        double roll=random.nextDouble()*total; Prize chosen=prizes.get(prizes.size()-1);
        for(Prize prize:prizes){roll-=prize.weight;if(roll<=0){chosen=prize;break;}}
        // Награда определяется один раз до начала визуальной рулетки. Анимация не меняет шансы.
        startPrizeAnimation(p,id,prizes,chosen,caseLocation);
    }

    private void startPrizeAnimation(Player p, String caseId, List<Prize> prizes, Prize chosen, String caseLocation) {
        UUID uuid=p.getUniqueId();
        Location center=caseCenters.get(caseLocation);
        if(center==null || center.getWorld()==null) {
            activeCaseLocks.remove(caseLocation,uuid);
            p.sendMessage(prefix()+color("&cНе удалось найти блок кейса. Награда не потеряна: "+chosen.display));
            for(String cmd:chosen.commands) Bukkit.dispatchCommand(Bukkit.getConsoleSender(),cmd.replace("%player%",p.getName()));
            return;
        }
        animatingPlayers.add(uuid);
        p.closeInventory();
        p.sendTitle(color("&d✦ ОТКРЫТИЕ КЕЙСА ✦"),color("&7Награды вращаются вокруг сундука..."),5,35,10);
        World world=center.getWorld();
        int count=Math.max(7,Math.min(12,prizes.size()+3));
        List<Entity> displays=new ArrayList<>();
        List<ItemDisplay> itemDisplays=new ArrayList<>();
        List<TextDisplay> labels=new ArrayList<>();
        List<Prize> visuals=new ArrayList<>();
        for(int i=0;i<count;i++) {
            Prize visual=prizes.get(random.nextInt(prizes.size()));
            visuals.add(visual);
            Location spawn=center.clone().add(0,0.9,0);
            ItemDisplay item=world.spawn(spawn,ItemDisplay.class);
            item.setItemStack(new ItemStack(visual.icon));
            item.setPersistent(false); item.setGravity(false); item.setInvulnerable(true); item.setSilent(true);
            item.setTransformation(new Transformation(new Vector3f(0f,0f,0f), new org.joml.Quaternionf(), new Vector3f(0.36f,0.36f,0.36f), new org.joml.Quaternionf()));
            TextDisplay label=world.spawn(spawn.clone().add(0,0.28,0),TextDisplay.class);
            label.setText(color("&f"+visual.display));
            label.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
            label.setSeeThrough(true); label.setShadowed(true); label.setDefaultBackground(false);
            label.setPersistent(false); label.setGravity(false);
            itemDisplays.add(item); labels.add(label); displays.add(item); displays.add(label);
        }
        orbitDisplays.put(uuid,displays);
        new BukkitRunnable() {
            int tick=0;
            final int duration=100;
            @Override public void run() {
                if(!p.isOnline() || !center.getChunk().isLoaded()) { cleanup(); return; }
                tick++;
                double progress=Math.min(1.0,(double)tick/duration);
                double radius=1.05-0.58*progress;
                int removeCount=Math.min(itemDisplays.size()-1, tick/10);
                for(int i=0;i<itemDisplays.size();i++) {
                    ItemDisplay item=itemDisplays.get(i); TextDisplay label=labels.get(i);
                    if(!item.isValid()) continue;
                    if(i<removeCount) { item.remove(); label.remove(); continue; }
                    double angle=(tick*0.17)+(Math.PI*2*i/count);
                    // Наклонённая сферическая орбита: предметы проходят сверху, по бокам и снизу сундука.
                    double vertical=Math.sin(angle*1.35 + i*0.42)*0.82;
                    double side=Math.cos(angle)*radius;
                    double depth=Math.sin(angle)*radius;
                    Location pos=center.clone().add(side,0.9+vertical,depth);
                    item.teleport(pos);
                    label.teleport(pos.clone().add(0,0.30,0));
                }
                if(tick%5==0) world.playSound(center,Sound.BLOCK_AMETHYST_BLOCK_CHIME,0.48f,(float)(0.75+progress*0.9));
                world.spawnParticle(Particle.END_ROD,center.clone().add(0,0.9,0),1,0.28,0.28,0.28,0.005);
                if(tick>=duration) {
                    for(Entity e:displays) if(e.isValid()) e.remove();
                    displays.clear();
                    Location reveal=center.clone().add(0,1.05,0);
                    ItemDisplay winner=world.spawn(reveal,ItemDisplay.class);
                    winner.setItemStack(new ItemStack(chosen.icon)); winner.setPersistent(false); winner.setGravity(false); winner.setInvulnerable(true); winner.setSilent(true);
                    winner.setTransformation(new Transformation(new Vector3f(0f,0f,0f), new org.joml.Quaternionf(), new Vector3f(0.48f,0.48f,0.48f), new org.joml.Quaternionf()));
                    TextDisplay winnerLabel=world.spawn(reveal.clone().add(0,0.42,0),TextDisplay.class);
                    winnerLabel.setText(color("&d✦ &f"+chosen.display+" &d✦"));
                    winnerLabel.setBillboard(org.bukkit.entity.Display.Billboard.CENTER); winnerLabel.setSeeThrough(true); winnerLabel.setShadowed(true); winnerLabel.setDefaultBackground(false); winnerLabel.setPersistent(false);
                    displays.add(winner); displays.add(winnerLabel);
                    world.spawnParticle(Particle.TOTEM_OF_UNDYING,reveal,35,0.35,0.45,0.35,0.08);
                    world.spawnParticle(Particle.FIREWORK,reveal,28,0.35,0.4,0.35,0.06);
                    world.spawnParticle(Particle.FLASH,reveal,1,0.1,0.1,0.1,0);
                    world.playSound(center,Sound.ENTITY_FIREWORK_ROCKET_BLAST,0.85f,1.15f);
                    world.playSound(center,Sound.UI_TOAST_CHALLENGE_COMPLETE,0.8f,1.0f);
                    p.sendTitle(color("&f✧ &dПОЗДРАВЛЯЕМ! &f✧"),color("&fВы выиграли: "+chosen.display),5,55,15);
                    p.sendMessage(prefix()+color("&aВы выиграли &f"+chosen.display+"&a!"));
                    for(String cmd:chosen.commands) Bukkit.dispatchCommand(Bukkit.getConsoleSender(),cmd.replace("%player%",p.getName()));
                    String announce=getConfig().getString("messages.broadcast","&d✦ &f%player% &7выиграл &d%prize% &7в кейсе %case%!");
                    if(getConfig().getBoolean("messages.broadcast-enabled",true)) Bukkit.broadcastMessage(color(announce.replace("%player%",p.getName()).replace("%prize%",chosen.display).replace("%case%",ChatColor.stripColor(caseName(caseId)))));
                    new BukkitRunnable(){@Override public void run(){cleanup();}}.runTaskLater(SteetHolyCasesPlugin.this,35L);
                    cancel(); return;
                }
            }
            private void cleanup() {
                for(Entity e:displays) if(e.isValid()) e.remove();
                orbitDisplays.remove(uuid); animatingPlayers.remove(uuid); activeCaseLocks.remove(caseLocation,uuid);
                cancel();
            }
        }.runTaskTimer(this,1L,1L);
    }
    private record Prize(String id,String display,double weight,List<String> commands,Material icon){}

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
