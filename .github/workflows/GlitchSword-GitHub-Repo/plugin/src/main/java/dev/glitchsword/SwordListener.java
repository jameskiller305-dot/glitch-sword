package dev.glitchsword;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.*;

/** All Glitch Sword behaviour: mode switching, abilities, passives and the Red Screen of Death ultimate. */
public final class SwordListener implements Listener {

    private static final Random RND = new Random();
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    /** A System Overwrite corruption zone. */
    private static final class Zone {
        Location c;
        double r;
        long end;
        long nextBurst;
        UUID owner;
        ItemDisplay blade;
    }

    private final GlitchSwordPlugin plugin;
    private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
    private final Map<UUID, Integer> charge = new HashMap<>();
    private final Map<UUID, Integer> corruption = new HashMap<>();   // Corrupted Data hit counter
    private final Set<UUID> corrupted = new HashSet<>();             // Fatal Error victims
    private final List<Zone> zones = new ArrayList<>();
    private long gt = 0;
    private boolean inAbility = false;

    public SwordListener(GlitchSwordPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickZones, 2L, 2L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::heldBuffs, 10L, 10L);
    }

    public void shutdown() {
        for (Zone z : zones) if (z.blade != null) z.blade.remove();
        zones.clear();
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private double d(String path, double def) {
        return cfg().getDouble("sword." + path, def);
    }

    // ================================================================ helpers

    private boolean ready(Player p, String key, double seconds) {
        Map<String, Long> m = cooldowns.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        long now = System.currentTimeMillis();
        Long until = m.get(key);
        if (until != null && until > now) {
            p.sendActionBar(Items.line("Cooldown: " + String.format("%.1f", (until - now) / 1000.0) + "s", 0xFF5555));
            return false;
        }
        m.put(key, now + (long) (seconds * 1000));
        return true;
    }

    private void addCharge(Player p, int amount) {
        int need = (int) d("ultimate.charge-needed", 100);
        int c = Math.min(need, charge.getOrDefault(p.getUniqueId(), 0) + amount);
        charge.put(p.getUniqueId(), c);
        if (c >= need) {
            p.sendActionBar(Items.line("RED SCREEN OF DEATH READY  [Q]", 0xFF3B3B));
        } else {
            p.sendActionBar(Items.line("Red Screen charge: " + (c * 100 / need) + "%", 0xFF7A7A));
        }
    }

    private boolean validTarget(LivingEntity e, Player src) {
        if (e.isDead() || e instanceof ArmorStand) return false;
        if (src != null && e.equals(src)) return false;
        if (e instanceof Player pl && (pl.getGameMode() == GameMode.CREATIVE || pl.getGameMode() == GameMode.SPECTATOR)) return false;
        if (src != null && e instanceof Tameable t && src.getUniqueId().equals(t.getOwnerUniqueId())) return false;
        return true;
    }

    private List<LivingEntity> targets(Location c, double r, Player src) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : c.getNearbyLivingEntities(r, Math.max(4, r / 2), r)) {
            if (validTarget(e, src) && horiz(e.getLocation(), c) <= r) out.add(e);
        }
        return out;
    }

    private static double horiz(Location a, Location b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Damage that does not re-trigger the sword's own passives. */
    private void hurt(LivingEntity e, double amount, Player src) {
        inAbility = true;
        try {
            if (src != null && src.isOnline()) e.damage(amount, src);
            else e.damage(amount);
        } finally {
            inAbility = false;
        }
    }

    private static Particle.DustOptions dust(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), Math.min(3.9f, size));
    }

    private static int redColor() {
        return switch (RND.nextInt(5)) {
            case 0 -> 0xFF1010;
            case 1 -> 0x050505;
            case 2 -> 0xB00000;
            case 3 -> 0xFF5A3B;
            default -> 0xFFFFFF;
        };
    }

    private void freeze(LivingEntity e, int ticks) {
        e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 6, false, false, false));
        e.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, 200, false, false, false));
        e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 18, 0.3, 0.6, 0.3, 0, dust(0xFF2020, 1.2f));
        e.getWorld().playSound(e.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 0.5f + RND.nextFloat());
    }

    private void heal(Player p, double amount) {
        if (p.isDead() || !p.isOnline() || amount <= 0) return;
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        p.setHealth(Math.min(cap, p.getHealth() + amount));
    }

    private void hideEquipment(LivingEntity e) {
        for (Player viewer : e.getTrackedBy()) {
            for (EquipmentSlot s : SLOTS) viewer.sendEquipmentChange(e, s, new ItemStack(Material.AIR));
        }
    }

    private void restoreEquipment(LivingEntity e) {
        EntityEquipment eq = e.getEquipment();
        if (eq == null) return;
        for (Player viewer : e.getTrackedBy()) {
            for (EquipmentSlot s : SLOTS) viewer.sendEquipmentChange(e, s, eq.getItem(s));
        }
    }

    /** A little red square that shrinks away: the "disappearing pixels". */
    private void pixel(Location l, double size, int life) {
        World w = l.getWorld();
        BlockDisplay b = w.spawn(l, BlockDisplay.class, e -> {
            e.setBlock((RND.nextInt(4) == 0 ? Material.BLACK_CONCRETE : Material.RED_CONCRETE).createBlockData());
            e.setBrightness(new Display.Brightness(15, 15));
            e.setPersistent(false);
            float s = (float) size;
            e.setTransformation(new Transformation(new Vector3f(-s / 2, -s / 2, -s / 2), new AxisAngle4f(),
                    new Vector3f(s, s, s), new AxisAngle4f()));
        });
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!b.isValid()) return;
            b.setInterpolationDelay(0);
            b.setInterpolationDuration(life);
            b.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0f, 0f, 0f), new AxisAngle4f()));
        }, 1L);
        Bukkit.getScheduler().runTaskLater(plugin, b::remove, life + 3L);
    }

    // ============================================================ held in hand

    private void heldBuffs() {
        if (!cfg().getBoolean("sword.held-buffs.enabled", true)) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (Cutscene.isActive(p) || p.isDead()) continue;
            if (!Items.isGlitchSword(p.getInventory().getItemInMainHand())) continue;
            int str = cfg().getInt("sword.held-buffs.strength", 1);
            int spd = cfg().getInt("sword.held-buffs.speed", 1);
            int res = cfg().getInt("sword.held-buffs.resistance", 0);
            if (str >= 0) p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 60, str, false, false, true));
            if (spd >= 0) p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, spd, false, false, true));
            if (res >= 0) p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, res, false, false, true));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitBoost(EntityDamageByEntityEvent e) {
        if (inAbility) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)) return;
        if (!Items.isGlitchSword(p.getInventory().getItemInMainHand()) || !validTarget(v, p)) return;
        e.setDamage(e.getDamage() * d("damage-multiplier", 1.8));
    }

    // ============================================================ mode switch

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        ItemStack main = p.getInventory().getItemInMainHand();
        if (!Items.isGlitchSword(main)) return;
        e.setCancelled(true);
        int nm = 1 - Items.mode(main);
        Items.applySword(main, nm);
        p.getInventory().setItemInMainHand(main);
        Location l = p.getLocation().add(0, 1.2, 0);
        for (int i = 0; i < 24; i++) {
            p.getWorld().spawnParticle(Particle.DUST, l, 1, 0.6, 0.6, 0.6, 0, dust(redColor(), 1.8f));
        }
        p.getWorld().playSound(l, Sound.BLOCK_BEACON_POWER_SELECT, 1f, nm == 0 ? 1.4f : 0.6f);
        p.sendActionBar(Items.line("Mode: " + (nm == 0 ? "Corrupted" : "Deleted"), nm == 0 ? Items.COLOR_CORRUPTED : Items.COLOR_DELETED));
    }

    // ================================================================ triggers

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!Items.isGlitchSword(it)) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getType().isInteractable() && !p.isSneaking()) return;
        e.setCancelled(true);
        if (Cutscene.isActive(p)) return;
        int mode = Items.mode(it);
        if (p.isSneaking()) {
            if (mode == 0) dataCollapse(p);
            else systemOverwrite(p);
        } else {
            if (mode == 0) codebreaker(p);
            else fileNotFound(p);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (!Items.isGlitchSword(e.getItemDrop().getItemStack())) return;
        e.setCancelled(true);
        ultimate(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (inAbility) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)) return;
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!Items.isGlitchSword(it) || !validTarget(v, p)) return;
        addCharge(p, (int) d("ultimate.charge-per-hit", 18));
        heal(p, e.getFinalDamage() * d("lifesteal", 0.12));
        if (Items.mode(it) == 0) {
            if (RND.nextDouble() < d("fatal-error.chance", 0.45)) fatalError(v, p);
        } else {
            corruptedData(v, p);
        }
    }

    // ============================================================== passives

    /** Passive (Corrupted): the target is corrupted and takes damage over time. */
    private void fatalError(LivingEntity v, Player attacker) {
        if (!corrupted.add(v.getUniqueId())) return;
        final double dmg = d("fatal-error.damage", 2.5);
        final int pulses = (int) d("fatal-error.pulses", 10);
        v.getWorld().playSound(v.getLocation(), Sound.ENTITY_WITHER_HURT, 0.8f, 1.6f);
        new BukkitRunnable() {
            int n = 0;

            @Override
            public void run() {
                n++;
                if (!v.isValid() || v.isDead() || n > pulses) {
                    corrupted.remove(v.getUniqueId());
                    cancel();
                    return;
                }
                hurt(v, dmg, attacker);
                Location l = v.getLocation().add(0, 1, 0);
                v.getWorld().spawnParticle(Particle.DUST, l, 14, 0.35, 0.6, 0.35, 0, dust(redColor(), 1.5f));
                if (n % 2 == 0) pixel(l.clone().add((RND.nextDouble() - 0.5) * 0.8, RND.nextDouble() * 0.8, (RND.nextDouble() - 0.5) * 0.8), 0.25, 12);
            }
        }.runTaskTimer(plugin, 10L, 10L);
    }

    /** Passive (Deleted): hits build corruption; at maximum the next hit does bonus damage and launches the enemy. */
    private void corruptedData(LivingEntity v, Player p) {
        int max = (int) d("corrupted-data.hits", 3);
        int have = corruption.getOrDefault(p.getUniqueId(), 0);
        if (have >= max) {
            corruption.put(p.getUniqueId(), 0);
            hurt(v, d("corrupted-data.bonus-damage", 20), p);
            Vector away = v.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = p.getLocation().getDirection().setY(0);
            v.setVelocity(away.normalize().multiply(1.9).setY(0.55));
            Location l = v.getLocation().add(0, 1, 0);
            v.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, l, 1, 0, 0, 0, 0);
            v.getWorld().spawnParticle(Particle.DUST, l, 40, 0.5, 0.7, 0.5, 0, dust(0xFF1010, 2.4f));
            for (int i = 0; i < 10; i++) pixel(l.clone().add((RND.nextDouble() - 0.5), (RND.nextDouble() - 0.5), (RND.nextDouble() - 0.5)), 0.3, 14);
            v.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.4f);
            p.sendActionBar(Items.line("CORRUPTION RELEASED", 0xFF3B3B));
        } else {
            corruption.put(p.getUniqueId(), have + 1);
            p.sendActionBar(Items.line("Corruption " + (have + 1) + " / " + max
                    + (have + 1 >= max ? "  - FULL" : ""), have + 1 >= max ? 0xFF3B3B : 0xFFB0B0));
        }
    }

    // =========================================================== Mode 1: Corrupted

    /** Ability 1: a wave of corrupted energy flies forward. */
    private void codebreaker(Player p) {
        if (!ready(p, "codebreaker", d("codebreaker.cooldown", 4))) return;
        final double dmg = d("codebreaker.damage", 22);
        final double range = d("codebreaker.range", 28);
        final Vector dir = p.getEyeLocation().getDirection().setY(0).normalize();
        final Vector right = dir.clone().crossProduct(new Vector(0, 1, 0)).normalize();
        final Location start = p.getLocation().add(0, 1.0, 0).add(dir.clone().multiply(1.2));
        final Set<UUID> hit = new HashSet<>();
        p.swingMainHand();
        p.getWorld().playSound(start, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.4f, 0.5f);
        p.getWorld().playSound(start, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.7f, 1.6f);
        new BukkitRunnable() {
            double dist = 0;

            @Override
            public void run() {
                dist += 1.4;
                Location c = start.clone().add(dir.clone().multiply(dist));
                World w = c.getWorld();
                if (dist > range || !c.getBlock().isPassable()) {
                    w.spawnParticle(Particle.DUST, c, 30, 0.8, 0.8, 0.8, 0, dust(0xFF1010, 2.2f));
                    cancel();
                    return;
                }
                // crescent: wide, curving back at the tips, three layers tall
                for (int i = -5; i <= 5; i++) {
                    Location pt = c.clone().add(right.clone().multiply(i * 0.6)).add(dir.clone().multiply(-Math.abs(i) * 0.13));
                    for (int layer = -1; layer <= 1; layer++) {
                        w.spawnParticle(Particle.DUST, pt.clone().add(0, layer * 0.55, 0), 1, 0.05, 0.05, 0.05, 0,
                                dust(layer == 0 ? 0xFF1010 : (RND.nextBoolean() ? 0x050505 : 0xB00000), 1.7f));
                    }
                }
                if (RND.nextInt(2) == 0) pixel(c.clone().add((RND.nextDouble() - 0.5) * 3, (RND.nextDouble() - 0.5) * 1.5, (RND.nextDouble() - 0.5) * 3), 0.25, 10);
                for (LivingEntity e : c.getNearbyLivingEntities(3.4, 2.2, 3.4)) {
                    if (!validTarget(e, p) || !hit.add(e.getUniqueId())) continue;
                    hurt(e, dmg, p);
                    e.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 100, 1, false, true, true));
                    e.setVelocity(dir.clone().multiply(0.5).setY(0.25));
                    w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 30, 0.4, 0.7, 0.4, 0, dust(0xFF1010, 2f));
                    w.playSound(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.6f);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** Ability 2: marks nearby enemies, then the marks explode. */
    private void dataCollapse(Player p) {
        final double R = d("data-collapse.radius", 14);
        List<LivingEntity> marked = targets(p.getLocation(), R, p);
        if (marked.isEmpty()) {
            p.sendActionBar(Items.line("Data Collapse: no targets nearby", 0xFF5555));
            return;
        }
        if (!ready(p, "datacollapse", d("data-collapse.cooldown", 8))) return;
        final double dmg = d("data-collapse.damage", 32);
        final int delay = (int) d("data-collapse.delay-ticks", 30);
        p.swingMainHand();
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.2f, 1.5f);
        final Map<LivingEntity, TextDisplay> marks = new HashMap<>();
        for (LivingEntity e : marked) {
            TextDisplay t = e.getWorld().spawn(e.getLocation().add(0, e.getHeight() + 0.5, 0), TextDisplay.class, td -> {
                td.text(Component.text("[ ERR ]", TextColor.color(0xFF2020)));
                td.setBillboard(Display.Billboard.CENTER);
                td.setBrightness(new Display.Brightness(15, 15));
                td.setBackgroundColor(Color.fromARGB(170, 0, 0, 0));
                td.setShadowed(true);
                td.setPersistent(false);
                td.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.3f, 1.3f, 1.3f), new AxisAngle4f()));
            });
            marks.put(e, t);
            e.getWorld().playSound(e.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.5f);
        }
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                for (Map.Entry<LivingEntity, TextDisplay> en : marks.entrySet()) {
                    LivingEntity e = en.getKey();
                    TextDisplay td = en.getValue();
                    if (!e.isValid() || !td.isValid()) continue;
                    td.teleport(e.getLocation().add(0, e.getHeight() + 0.5, 0));
                    if (t % 4 == 0) {
                        td.text(Component.text(t % 8 == 0 ? "[ ERR ]" : "[ #@% ]", TextColor.color(t % 8 == 0 ? 0xFF2020 : 0xFFFFFF)));
                        e.getWorld().playSound(e.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.6f, 0.5f + t / (float) delay * 1.5f);
                    }
                }
                if (t < delay) return;
                cancel();
                for (Map.Entry<LivingEntity, TextDisplay> en : marks.entrySet()) {
                    LivingEntity e = en.getKey();
                    en.getValue().remove();
                    if (!e.isValid() || e.isDead()) continue;
                    Location l = e.getLocation().add(0, 1, 0);
                    World w = l.getWorld();
                    hurt(e, dmg, p);
                    w.spawnParticle(Particle.EXPLOSION_EMITTER, l, 1, 0, 0, 0, 0);
                    // pixelated explosion: little red and black cubes fly outwards and shrink away
                    for (int i = 0; i < 14; i++) {
                        pixel(l.clone().add((RND.nextDouble() - 0.5) * 1.4, (RND.nextDouble() - 0.5) * 1.4, (RND.nextDouble() - 0.5) * 1.4), 0.3 + RND.nextDouble() * 0.2, 16);
                    }
                    w.spawnParticle(Particle.DUST, l, 60, 0.7, 0.9, 0.7, 0, dust(0xFF1010, 2.6f));
                    w.spawnParticle(Particle.DUST, l, 30, 0.7, 0.9, 0.7, 0, dust(0x050505, 2.6f));
                    w.playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.2f);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // ============================================================ Mode 2: Deleted

    /** Ability 1: dash forward, invisible, hurting everything on the way. */
    private void fileNotFound(Player p) {
        if (!ready(p, "filenotfound", d("file-not-found.cooldown", 4))) return;
        final double dmg = d("file-not-found.damage", 22);
        final int ticks = 7;
        final Vector dir = p.getEyeLocation().getDirection().setY(0).normalize();
        final Set<UUID> hit = new HashSet<>();
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, ticks + 14, 0, false, false, false));
        hideEquipment(p);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.5f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                if (!p.isOnline() || p.isDead() || t > ticks) {
                    cancel();
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline()) restoreEquipment(p);
                    }, 14L);
                    return;
                }
                Location feet = p.getLocation();
                Location ahead = feet.clone().add(dir.clone().multiply(1.3));
                if (!ahead.getBlock().isPassable() || !ahead.clone().add(0, 1, 0).getBlock().isPassable()) {
                    t = ticks;      // blocked: end the dash
                } else {
                    p.setVelocity(dir.clone().multiply(1.75).setY(p.isOnGround() ? 0.08 : p.getVelocity().getY()));
                }
                p.setFallDistance(0f);
                World w = feet.getWorld();
                // trail of disappearing red pixels
                for (int i = 0; i < 4; i++) {
                    pixel(feet.clone().add((RND.nextDouble() - 0.5) * 0.9, 0.2 + RND.nextDouble() * 1.7, (RND.nextDouble() - 0.5) * 0.9),
                            0.22 + RND.nextDouble() * 0.25, 10 + RND.nextInt(12));
                }
                w.spawnParticle(Particle.DUST, feet.clone().add(0, 1, 0), 8, 0.3, 0.7, 0.3, 0, dust(redColor(), 1.4f));
                for (LivingEntity e : feet.getNearbyLivingEntities(2.0, 1.6, 2.0)) {
                    if (!validTarget(e, p) || !hit.add(e.getUniqueId())) continue;
                    hurt(e, dmg, p);
                    e.setVelocity(dir.clone().multiply(0.7).setY(0.3));
                    w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 30, 0.4, 0.7, 0.4, 0, dust(0xFF1010, 2f));
                    w.playSound(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.5f);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** Ability 2: stab the sword into the ground, creating a red corruption zone. */
    private void systemOverwrite(Player p) {
        if (!ready(p, "overwrite", d("system-overwrite.cooldown", 11))) return;
        Zone z = new Zone();
        z.c = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(1.8));
        z.c.setY(p.getLocation().getY());
        z.r = d("system-overwrite.radius", 11);
        z.end = gt + (long) (d("system-overwrite.seconds", 12) * 10);
        z.nextBurst = gt + 20;
        z.owner = p.getUniqueId();
        World w = z.c.getWorld();
        // the sword, stabbed into the ground
        z.blade = w.spawn(z.c.clone().add(0, 1.25, 0), ItemDisplay.class, e -> {
            ItemStack it = new ItemStack(Material.PAPER);
            ItemMeta m = it.getItemMeta();
            m.setItemModel(NamespacedKey.fromString("glitchsword:glitch_sword_deleted"));
            it.setItemMeta(m);
            e.setItemStack(it);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            e.setBillboard(Display.Billboard.VERTICAL);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(2.0f);
            e.setPersistent(false);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f((float) Math.toRadians(-135), 0, 0, 1),
                    new Vector3f(3.2f, 3.2f, 3.2f), new AxisAngle4f()));
        });
        p.swingMainHand();
        w.playSound(z.c, Sound.BLOCK_ANVIL_LAND, 1.5f, 0.5f);
        w.playSound(z.c, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.7f);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, z.c, 1, 0, 0, 0, 0);
        for (int i = 0; i < 16; i++) pixel(z.c.clone().add((RND.nextDouble() - 0.5) * 2, 0.2, (RND.nextDouble() - 0.5) * 2), 0.3, 16);
        zones.add(z);
    }

    // ================================================================ zones

    private void tickZones() {
        gt += 2;
        Iterator<Zone> it = zones.iterator();
        while (it.hasNext()) {
            Zone z = it.next();
            World w = z.c.getWorld();
            if (gt >= z.end || w == null) {
                if (z.blade != null) z.blade.remove();
                it.remove();
                continue;
            }
            Player owner = Bukkit.getPlayer(z.owner);
            // red ring and rising pixel dust
            for (int k = 0; k < 36; k++) {
                double a = k * Math.PI * 2 / 36;
                w.spawnParticle(Particle.DUST, z.c.clone().add(Math.cos(a) * z.r, 0.15, Math.sin(a) * z.r), 1, 0, 0, 0, 0, dust(0xFF1010, 1.5f));
            }
            for (int k = 0; k < 10; k++) {
                double a = RND.nextDouble() * Math.PI * 2;
                double rr = Math.sqrt(RND.nextDouble()) * z.r;
                w.spawnParticle(Particle.DUST, z.c.clone().add(Math.cos(a) * rr, 0.1 + RND.nextDouble() * 0.5, Math.sin(a) * rr),
                        1, 0, 0, 0, 0, dust(RND.nextBoolean() ? 0xB00000 : 0x050505, 1.8f));
            }
            for (LivingEntity e : targets(z.c, z.r, owner)) {
                e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 1, false, false, true));
                e.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 30, 0, false, false, true));
            }
            // periodic bursts of corrupted energy
            if (gt >= z.nextBurst) {
                z.nextBurst = gt + 30;
                w.playSound(z.c, Sound.ENTITY_WARDEN_SONIC_BOOM, 1f, 1.5f);
                for (LivingEntity e : targets(z.c, z.r, owner)) {
                    hurt(e, d("system-overwrite.burst-damage", 10), owner);
                    e.setVelocity(new Vector(0, 0.55, 0));
                    Location l = e.getLocation();
                    for (int y = 0; y < 6; y++) {
                        w.spawnParticle(Particle.DUST, l.clone().add(0, y * 0.5, 0), 6, 0.25, 0.1, 0.25, 0, dust(0xFF1010, 2f));
                    }
                    pixel(l.clone().add(0, 1, 0), 0.3, 14);
                }
                for (int i = 0; i < 12; i++) {
                    double a = RND.nextDouble() * Math.PI * 2;
                    double rr = RND.nextDouble() * z.r;
                    pixel(z.c.clone().add(Math.cos(a) * rr, 0.3, Math.sin(a) * rr), 0.35, 14);
                }
            }
        }
    }

    // ================================================================ ultimate

    private void ultimate(Player p) {
        int need = (int) d("ultimate.charge-needed", 100);
        if (Cutscene.isActive(p)) return;
        if (charge.getOrDefault(p.getUniqueId(), 0) < need) {
            p.sendActionBar(Items.line("Red Screen of Death is not charged yet (" + charge.getOrDefault(p.getUniqueId(), 0) * 100 / need + "%)", 0xFF5555));
            return;
        }
        if (!ready(p, "ultimate", d("ultimate.cooldown", 15))) return;
        charge.put(p.getUniqueId(), 0);
        final double R = d("ultimate.radius", 22);
        final int T = Math.max(80, (int) d("ultimate.animation-ticks", 160));
        final int freezeAt = (int) (T * 0.5);
        final Location center = p.getLocation().clone();
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, T + 100, 4, false, false, false));
        center.getWorld().playSound(center, Sound.ENTITY_WARDEN_SONIC_CHARGE, 2f, 0.5f);
        Bukkit.broadcast(Items.line(p.getName() + " raises the Glitch Sword... RED SCREEN OF DEATH.", 0xFF3B3B));

        final UltimateAnimation anim = new UltimateAnimation(plugin, p, R, T);
        new BukkitRunnable() {
            int t = 0;
            List<LivingEntity> frozen = new ArrayList<>();

            @Override
            public void run() {
                t++;
                if (!p.isOnline() || p.isDead()) {
                    anim.finish();
                    cancel();
                    return;
                }
                if (t < T) anim.tick(t);
                World w = center.getWorld();
                // phase 1: the sky turns red and the area starts to corrupt
                if (t <= freezeAt) {
                    double rad = R * (t / (double) freezeAt);
                    for (int k = 0; k < 30; k++) {
                        double ang = RND.nextDouble() * Math.PI * 2;
                        double rr = RND.nextDouble() * rad;
                        w.spawnParticle(Particle.DUST, center.clone().add(Math.cos(ang) * rr, RND.nextDouble() * 4, Math.sin(ang) * rr),
                                1, 0, 0, 0, 0, dust(redColor(), 2f));
                    }
                    if (t % 5 == 0) w.playSound(center, Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, 0.5f + RND.nextFloat() * 1.5f);
                }
                // phase 2: enemies freeze while the error screen fills with text
                if (t == freezeAt) {
                    frozen = targets(center, R, p);
                    for (LivingEntity e : frozen) {
                        freeze(e, T - freezeAt + 10);
                        if (e instanceof Player vp) {
                            vp.showTitle(Title.title(Component.text("RED SCREEN", TextColor.color(0xFF3B3B)),
                                    Component.text("A fatal exception has occurred.", TextColor.color(0xFFFFFF)),
                                    Title.Times.times(Duration.ZERO, Duration.ofMillis(2200), Duration.ofMillis(300))));
                        }
                    }
                    w.playSound(center, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 2f, 0.5f);
                    w.spawnParticle(Particle.DUST, center.clone().add(0, 1, 0), 500, R / 2, 3, R / 2, 0, dust(0xB00000, 3f));
                }
                // phase 3: bursts of corrupted energy strike the frozen
                if (t > freezeAt && t < T && t % 10 == 0) {
                    for (LivingEntity e : targets(center, R, p)) {
                        hurt(e, d("ultimate.burst-damage", 8), p);
                        Location l = e.getLocation();
                        for (int y = 0; y < 10; y++) {
                            w.spawnParticle(Particle.DUST, l.clone().add(0, y * 0.6, 0), 4, 0.2, 0.1, 0.2, 0, dust(y % 2 == 0 ? 0xFF1010 : 0xFFFFFF, 2f));
                        }
                        w.playSound(l, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.8f, 1.6f);
                    }
                }
                if (t > freezeAt && t < T && t % 3 == 0) {
                    for (int k = 0; k < 40; k++) {
                        double ang = RND.nextDouble() * Math.PI * 2;
                        double rr = RND.nextDouble() * R;
                        w.spawnParticle(Particle.DUST, center.clone().add(Math.cos(ang) * rr, RND.nextDouble() * 5, Math.sin(ang) * rr),
                                1, 0, 0, 0, 0, dust(RND.nextBoolean() ? 0xFF1010 : 0x050505, 2.2f));
                    }
                }
                // phase 4: the system crashes
                if (t >= T) {
                    cancel();
                    anim.finish();
                    w.spawnParticle(Particle.EXPLOSION_EMITTER, center.clone().add(0, 1, 0), 8, R / 3, 1.5, R / 3, 0);
                    w.spawnParticle(Particle.DUST, center.clone().add(0, 1, 0), 800, R / 2, 3, R / 2, 0, dust(0x050505, 3f));
                    w.spawnParticle(Particle.DUST, center.clone().add(0, 1, 0), 700, R / 2, 3, R / 2, 0, dust(0xFF1010, 3f));
                    for (int i = 0; i < 30; i++) {
                        pixel(center.clone().add((RND.nextDouble() - 0.5) * R, 1 + RND.nextDouble() * 5, (RND.nextDouble() - 0.5) * R), 0.5, 20);
                    }
                    w.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.5f);
                    w.playSound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 3f, 0.5f);
                    for (LivingEntity e : targets(center, R + 2, p)) {
                        hurt(e, d("ultimate.damage", 60), p);
                        Vector away = e.getLocation().toVector().subtract(center.toVector()).setY(0);
                        if (away.lengthSquared() < 0.01) away = new Vector(RND.nextDouble() - 0.5, 0, RND.nextDouble() - 0.5);
                        away.normalize().multiply(3.0);
                        e.setVelocity(away.setY(1.1));
                    }
                    heal(p, d("ultimate.heal", 12));
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }
}
