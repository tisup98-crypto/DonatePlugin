package ru.example.donate;

import cn.nukkit.Player;
import cn.nukkit.command.CommandSender;
import cn.nukkit.command.PluginCommand;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.Listener;
import cn.nukkit.event.player.PlayerJoinEvent;
import cn.nukkit.permission.PermissionAttachment;
import cn.nukkit.plugin.PluginBase;
import cn.nukkit.scheduler.Task;
import cn.nukkit.utils.Config;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class DonatePlugin extends PluginBase {

    private DonateManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        manager = new DonateManager();
        manager.load();

        getServer().getPluginManager().registerEvents(new JoinListener(), this);

        getServer().getCommandMap().register("donate", new CmdDonate());
        getServer().getCommandMap().register("donate", new CmdFc());
        getServer().getCommandMap().register("donate", new CmdGrant());
        getServer().getCommandMap().register("donate", new CmdGiveFc());
        getServer().getCommandMap().register("donate", new CmdSetFc());
        getServer().getCommandMap().register("donate", new CmdDonSalary());

        getServer().getScheduler().scheduleRepeatingTask(this, new Task() {
            @Override
            public void run(int currentTick) {
                manager.checkExpirations();
            }
        }, 20 * 60);

        getLogger().info("DonatePlugin включён");
    }

    @Override
    public void onDisable() {
        if (manager != null) manager.save();
    }

    public static class PlayerData {
        public String name;
        public int fc;
        public String rank;
        public long expiresAt;
        public long lastSalary;
    }

    public class DonateManager {

        private Config data;
        private final Map<UUID, PlayerData> cache = new HashMap<>();

        public void load() {
            data = new Config(new File(getDataFolder(), "donations.yml"), Config.YAML);
        }

        public void save() {
            for (Map.Entry<UUID, PlayerData> e : cache.entrySet()) {
                write(e.getKey(), e.getValue());
            }
            data.save(true);
        }

        private void write(UUID uuid, PlayerData d) {
            String p = "players." + uuid;
            data.set(p + ".name", d.name);
            data.set(p + ".fc", d.fc);
            data.set(p + ".rank", d.rank);
            data.set(p + ".expiresAt", d.expiresAt);
            data.set(p + ".lastSalary", d.lastSalary);
        }

        public PlayerData get(UUID uuid, String name) {
            PlayerData d = cache.get(uuid);
            if (d == null) {
                d = new PlayerData();
                String p = "players." + uuid;
                d.name = data.getString(p + ".name", name);
                d.fc = data.getInt(p + ".fc", 0);
                d.rank = data.getString(p + ".rank", null);
                d.expiresAt = data.getLong(p + ".expiresAt", 0L);
                d.lastSalary = data.getLong(p + ".lastSalary", 0L);
                cache.put(uuid, d);
            }
            return d;
        }

        public int getFc(UUID uuid, String name) {
            return get(uuid, name).fc;
        }

        public void addFc(UUID uuid, String name, int amount) {
            PlayerData d = get(uuid, name);
            d.fc += amount;
            write(uuid, d);
            data.save(true);
        }

        public void setFc(UUID uuid, String name, int amount) {
            PlayerData d = get(uuid, name);
            d.fc = amount;
            write(uuid, d);
            data.save(true);
        }

        public void grant(Player target, String rank, int days) {
            PlayerData d = get(target.getUniqueId(), target.getName());
            d.rank = rank;
            d.expiresAt = System.currentTimeMillis() + days * 24L * 3600_000L;
            applyPermissions(target, d);
            write(target.getUniqueId(), d);
            data.save(true);
        }

        private void applyPermissions(Player player, PlayerData d) {
            for (PermissionAttachment att : player.getAttachments()) {
                if (att.getPlugin() == DonatePlugin.this) {
                    player.removeAttachment(att);
                }
            }
            if (d.rank == null) {
                return;
            }
            PermissionAttachment att = player.addAttachment(DonatePlugin.this);
            for (String perm : getConfig().getStringList("ranks." + d.rank + ".permissions")) {
                att.setPermission(perm, true);
            }
            player.recalculatePermissions();
        }

        public void applyOnJoin(Player player) {
            PlayerData d = get(player.getUniqueId(), player.getName());
            long now = System.currentTimeMillis();
            if (d.rank != null && d.expiresAt > 0 && d.expiresAt < now) {
                d.rank = null;
                d.expiresAt = 0;
                write(player.getUniqueId(), d);
                data.save(true);
                player.sendMessage("§eВаш донат-ранг истёк. Продлить можно на сайте проекта.");
            } else if (d.rank != null) {
                applyPermissions(player, d);
            }
        }

        public void checkExpirations() {
            long now = System.currentTimeMillis();
            for (Player player : getServer().getOnlinePlayers().values()) {
                PlayerData d = get(player.getUniqueId(), player.getName());
                if (d.rank != null && d.expiresAt > 0 && d.expiresAt < now) {
                    d.rank = null;
                    d.expiresAt = 0;
                    applyPermissions(player, d);
                    write(player.getUniqueId(), d);
                    data.save(true);
                    player.sendMessage("§eВаш донат-ранг истёк. Продлить можно на сайте проекта.");
                }
            }
        }

        public boolean claimSalary(Player player) {
            PlayerData d = get(player.getUniqueId(), player.getName());
            if (d.rank == null) {
                return false;
            }
            long cooldown = getConfig().getInt("ranks." + d.rank + ".salary-cooldown-minutes", 60) * 60_000L;
            long now = System.currentTimeMillis();
            if (now - d.lastSalary < cooldown) {
                long left = (cooldown - (now - d.lastSalary)) / 1000;
                player.sendMessage(String.format("§cЗарплата будет доступна через %d мин %d сек.", left / 60, left % 60));
                return false;
            }
            int amount = getConfig().getInt("ranks." + d.rank + ".salary", 0);
            d.lastSalary = now;
            d.fc += amount;
            write(player.getUniqueId(), d);
            data.save(true);
            player.sendMessage("§aЗарплата: §f+" + amount + " ФК§a. Баланс: §f" + d.fc + " ФК");
            return true;
        }

        public boolean hasRank(UUID uuid, String name) {
            PlayerData d = get(uuid, name);
            return d.rank != null && (d.expiresAt <= 0 || d.expiresAt > System.currentTimeMillis());
        }
    }

    public class JoinListener implements Listener {
        @EventHandler
        public void onJoin(PlayerJoinEvent e) {
            manager.applyOnJoin(e.getPlayer());
        }
    }

    public class CmdDonate extends PluginCommand<DonatePlugin> {
        public CmdDonate() {
            super("donate", DonatePlugin.this);
            setDescription("Меню доната");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            sender.sendMessage("§6=== §fМагазин доната §6===");
            for (String rank : getConfig().getSection("ranks").getKeys(false)) {
                int price = getConfig().getInt("ranks." + rank + ".price");
                int days = getConfig().getInt("ranks." + rank + ".duration-days", 30);
                sender.sendMessage(String.format("§e%s §f— §a%d ФК §7(%d дн.)", rank, price, days));
            }
            if (sender instanceof Player) {
                Player p = (Player) sender;
                int fc = manager.getFc(p.getUniqueId(), p.getName());
                sender.sendMessage("§7Ваш баланс: §f" + fc + " ФК");
            }
            sender.sendMessage("§7Зарплата донатера: §f/donsalary");
            return true;
        }
    }

    public class CmdFc extends PluginCommand<DonatePlugin> {
        public CmdFc() {
            super("fc", DonatePlugin.this);
            setDescription("Баланс ФК");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (!(sender instanceof Player)) {
                return false;
            }
            Player p = (Player) sender;
            int fc = manager.getFc(p.getUniqueId(), p.getName());
            p.sendMessage("§aВаш баланс: §f" + fc + " ФК");
            return true;
        }
    }

    public class CmdGrant extends PluginCommand<DonatePlugin> {
        public CmdGrant() {
            super("grant", DonatePlugin.this);
            setDescription("Выдать донат игроку");
            setPermission("donate.admin");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (args.length < 2) {
                sender.sendMessage("§cИспользование: /grant <игрок> <ранг> [дней]");
                return false;
            }
            Player target = getServer().getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage("§cИгрок не найден или оффлайн.");
                return false;
            }
            String rank = args[1];
            if (!getConfig().getSection("ranks").getKeys(false).contains(rank)) {
                sender.sendMessage("§cНет такого ранга. Доступны: " + getConfig().getSection("ranks").getKeys(false));
                return false;
            }
            int days = 30;
            if (args.length >= 3) {
                try {
                    days = Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    sender.sendMessage("§cНеверное число дней.");
                    return false;
                }
            }
            manager.grant(target, rank, days);
            sender.sendMessage("§aРанг §f" + rank + "§a выдан игроку §f" + target.getName() + "§a на " + days + " дн.");
            target.sendMessage("§aВам выдан донат-ранг: §f" + rank + "§a (" + days + " дн.)");
            return true;
        }
    }

    public class CmdGiveFc extends PluginCommand<DonatePlugin> {
        public CmdGiveFc() {
            super("givefc", DonatePlugin.this);
            setDescription("Выдать ФК");
            setPermission("donate.admin");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (args.length < 2) {
                sender.sendMessage("§cИспользование: /givefc <ник> <кол-во>");
                return false;
            }
            Player p = getServer().getPlayerExact(args[0]);
            if (p == null) {
                sender.sendMessage("§cИгрок оффлайн — дождитесь его захода и повторите.");
                return false;
            }
            int amount;
            try {
                amount = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                sender.sendMessage("§cНеверное число: " + args[1]);
                return false;
            }
            manager.addFc(p.getUniqueId(), p.getName(), amount);
            sender.sendMessage("§aВыдано §f" + amount + " ФК §aигроку §f" + p.getName());
            p.sendMessage("§aВаш баланс пополнен на §f" + amount + " ФК§a!");
            return true;
        }
    }

    public class CmdSetFc extends PluginCommand<DonatePlugin> {
        public CmdSetFc() {
            super("setfc", DonatePlugin.this);
            setDescription("Установить баланс ФК");
            setPermission("donate.admin");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (args.length < 2) {
                sender.sendMessage("§cИспользование: /setfc <игрок> <кол-во>");
                return false;
            }
            Player target = getServer().getPlayerExact(args[0]);
            if (target == null) {
                sender.sendMessage("§cИгрок оффлайн.");
                return false;
            }
            try {
                int amount = Integer.parseInt(args[1]);
                manager.setFc(target.getUniqueId(), target.getName(), amount);
                sender.sendMessage("§aБаланс §f" + target.getName() + "§a = §f" + amount + " ФК");
            } catch (NumberFormatException e) {
                sender.sendMessage("§cНеверное число.");
            }
            return true;
        }
    }

    public class CmdDonSalary extends PluginCommand<DonatePlugin> {
        public CmdDonSalary() {
            super("donsalary", DonatePlugin.this);
            setDescription("Донатерская зарплата");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (!(sender instanceof Player)) {
                return false;
            }
            Player p = (Player) sender;
            if (!manager.hasRank(p.getUniqueId(), p.getName())) {
                p.sendMessage("§cЗарплата доступна только донатерам.");
                return true;
            }
            manager.claimSalary(p);
            return true;
        }
    }
}
