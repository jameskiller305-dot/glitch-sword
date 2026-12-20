package dev.glitchsword;

import org.bukkit.*;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * Every Glitched Fragment has its own ability: hold it and right-click. The fragment is not used up.
 * Cooldown, damage and radius of each one can be changed in config.yml under "fragments".
 */
public final class FragmentAbilities implements Listener {

    public static final String[] NAMES = {
            "Uncaught Exception", "Memory Violation", "Page Fault", "Illegal Opcode",
            "Illegal Operation", "Disk Failure", "Registry Override", "Protection Fault"};
    public static final String[] DESCS = {
            "Marks the ground you look at. A red bolt then strikes it.",
            "Rips every enemy nearby toward you.",
            "Blink forward through the gap in the code.",
            "Scrambles nearby enemies: blind, dizzy and turned around.",
            "Fires a piercing beam that cuts through everything.",
            "A shockwave spins outward and throws enemies away.",
            "Gain admin rights: Strength, Speed and Haste for a while.",
            "A shield of absorption and resistance, and a push to keep enemies back."};

    private static final double[] CD = {18, 22, 14, 28, 16, 20, 45, 40};
    private static final double[] DMG = {16, 6, 0, 0, 22, 10, 0, 0};
    private static final double[] RAD = {4, 10, 0, 12, 0, 9, 0, 5};
    private static final Random RND = new Random();

    private final GlitchSwordPlugin plugin;
    private final Map<UUID, Map<Integer, Long>> cooldowns = new HashMap<>();

    public FragmentAbilities(GlitchSwordPlugin plugin) {
        this.plugin = plugin;
    }

    private double v(int n, String key, double def) {
        return plugin.getConfig().getDouble("fragments." + n + "." + key, def);
    }

    // ================================================================ trigger

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        int n = Items.fragmentOf(it);
        if (n < 1 || n > 8) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getType().isInteractable() && !p.isSneaking()) return;
        e.setCancelled(true);
        if (Cutscene.isActive(p)) return;
        switch (n) {
            case 1 -> exception(p);
            case 2 -> memoryViolation(p);
            case 3 -> pageFault(p);
            case 4 -> illegalOpcode(p);
            case 5 -> illegalOperation(p);
            case 6 -> diskFailure(p);
            case 7 -> registryOverride(p);
            case 8 -> protectionFault(p);
            default -> {
            }
        }
    }

    // ================================================================ helpers

    private boolean ready(Player p, int n) {
        Map<Integer, Long> m = cooldowns.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        long now = System.currentTimeMillis();
        Long until = m.get(n);
        if (until != null && until > now) {
            p.sendActionBar(Items.line(NAMES[n - 1] + " cooldown: " + String.format("%.1f", (until - now) / 1000.0) + "s", 0xFF5555));
            return false;
        }
        m.put(n, now + (long) (v(n, "cooldown", CD[n - 1]) * 1000));
        p.sendActionBar(Items.line(NAMES[n - 1], Items.FRAG_COLORS[n - 1]));
        return true;
    }

    private boolean validTarget(LivingEntity e, Player src) {
        if (e.isDead() || e instanceof ArmorStand) return false;
        if (e.equals(src)) return false;
        if (e instanceof Player pl && (pl.getGameMode() == GameMode.CREATIVE || pl.getGameMode() == GameMode.SPECTATOR)) return false;
        if (e instanceof Tameable t && src.getUniqueId().equals(t.getOwnerUniqueId())) return false;
        return true;
    }

    private List<LivingEntity> targets(Location c, double r, Player src) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : c.getNearbyLivingEntities(r, Math.max(4, r / 2), r)) {
            if (!validTarget(e, src)) continue;
            double dx = e.getLocation().getX() - c.getX(), dz = e.getLocation().getZ() - c.getZ();
            if (Math.sqrt(dx * dx + dz * dz) <= r) out.add(e);
        }
        return out;
    }

    private void hurt(LivingEntity e, double amount, Player src) {
        if (amount <= 0) return;
        if (src.isOnline()) e.damage(amount, src);
        else e.damage(amount);
    }

    private static Particle.DustOptions dust(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), Math.min(3.9f, size));
    }

    private static void ring(World w, Location c, double r, int points, int rgb, float size) {
        for (int k = 0; k < points; k++) {
            double a = k * Math.PI * 2 / points;
            w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(a) * r, 0.15, Math.sin(a) * r), 1, 0, 0, 0, 0, dust(rgb, size));
        }
    }

    // ================================================================ 1 Uncaught Exception

    private void exception(Player p) {
        World w = p.getWorld();
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult rt = w.rayTrace(eye, dir, 32, FluidCollisionMode.NEVER, true, 0.6,
                en -> en != p && en instanceof LivingEntity le && validTarget(le, p));
        Location tgt = rt == null ? eye.clone().add(dir.clone().multiply(32)) : rt.getHitPosition().toLocation(w);
        // find the ground below the aimed point
        for (int i = 0; i < 24 && tgt.getBlock().isPassable(); i++) tgt.add(0, -1, 0);
        tgt.setY(Math.floor(tgt.getY()) + 1.0);
        if (!ready(p, 1)) return;
        final Location target = tgt;
        final double rad = v(1, "radius", RAD[0]);
        final double dmg = v(1, "damage", DMG[0]);
        w.playSound(target, Sound.BLOCK_BEACON_ACTIVATE, 1.5f, 0.5f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                double shrink = rad * (1.0 - t / 14.0) + 0.6;
                ring(w, target, rad, 30, 0xFF1010, 1.6f);
                ring(w, target, shrink, 24, 0xFFFFFF, 1.2f);
                if (t % 4 == 0) w.playSound(target, Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.6f + t / 14f);
                if (t < 14) return;
                cancel();
                w.strikeLightningEffect(target);
                w.playSound(target, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2f, 1.3f);
                for (int y = 0; y < 30; y++) {
                    w.spawnParticle(Particle.DUST, target.clone().add(0, y, 0), 6, 0.3, 0.1, 0.3, 0, dust(y % 2 == 0 ? 0xFF1010 : 0xFFFFFF, 2.4f));
                }
                w.spawnParticle(Particle.EXPLOSION_EMITTER, target, 2, 0.6, 0.3, 0.6, 0);
                for (LivingEntity e : targets(target, rad, p)) {
                    hurt(e, dmg, p);
                    e.setVelocity(new Vector(0, 0.9, 0));
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ================================================================ 2 Memory Violation

    private void memoryViolation(Player p) {
        if (!ready(p, 2)) return;
        World w = p.getWorld();
        Location c = p.getLocation();
        double rad = v(2, "radius", RAD[1]);
        double dmg = v(2, "damage", DMG[1]);
        w.playSound(c, Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.4f, 1.6f);
        for (double r = 1; r <= rad; r += 1.5) ring(w, c, r, 24, 0xB00000, 1.5f);
        for (LivingEntity e : targets(c, rad, p)) {
            Vector pull = c.toVector().subtract(e.getLocation().toVector()).setY(0);
            if (pull.lengthSquared() > 0.01) e.setVelocity(pull.normalize().multiply(1.4).setY(0.35));
            hurt(e, dmg, p);
            e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 1, false, true, true));
            Location from = e.getLocation().add(0, 1, 0);
            Vector line = c.clone().add(0, 1, 0).toVector().subtract(from.toVector());
            double len = line.length();
            if (len > 0.1) {
                line.normalize();
                for (double d = 0; d < len; d += 0.6) {
                    w.spawnParticle(Particle.DUST, from.clone().add(line.clone().multiply(d)), 1, 0, 0, 0, 0, dust(0xFF3030, 1.3f));
                }
            }
        }
    }

    // ================================================================ 3 Page Fault

    private void pageFault(Player p) {
        World w = p.getWorld();
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult hit = w.rayTraceBlocks(eye, dir, 14, FluidCollisionMode.NEVER, true);
        double len = hit == null ? 14 : Math.max(0, hit.getHitPosition().distance(eye.toVector()) - 0.8);
        Location dest = null;
        for (double d = len; d >= 2; d -= 1) {
            Location c = eye.clone().add(dir.clone().multiply(d)).subtract(0, 1.62, 0);
            if (c.getBlock().isPassable() && c.clone().add(0, 1, 0).getBlock().isPassable()) {
                dest = c;
                break;
            }
        }
        if (dest == null) {
            p.sendActionBar(Items.line("Page Fault: no room to blink", 0xFF5555));
            return;
        }
        if (!ready(p, 3)) return;
        Location from = p.getLocation();
        dest.setYaw(from.getYaw());
        dest.setPitch(from.getPitch());
        Vector line = dest.toVector().subtract(from.toVector());
        double dist = line.length();
        line.normalize();
        for (double d = 0; d < dist; d += 0.5) {
            Location pt = from.clone().add(line.clone().multiply(d)).add(0, 1, 0);
            w.spawnParticle(Particle.DUST, pt, 2, 0.15, 0.4, 0.15, 0, dust(RND.nextBoolean() ? 0xFF3B8A : 0xFFFFFF, 1.6f));
        }
        w.playSound(from, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.6f);
        p.teleport(dest);
        p.setFallDistance(0f);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 100, 0, false, false, true));
        w.spawnParticle(Particle.DUST, dest.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0, dust(0xFF3B8A, 2f));
        w.playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 1.3f);
    }

    // ================================================================ 4 Illegal Opcode

    private void illegalOpcode(Player p) {
        if (!ready(p, 4)) return;
        World w = p.getWorld();
        Location c = p.getLocation();
        double rad = v(4, "radius", RAD[3]);
        w.playSound(c, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1.5f, 0.6f);
        for (double r = 1; r <= rad; r += 2) ring(w, c, r, 28, 0xD0103C, 1.5f);
        for (LivingEntity e : targets(c, rad, p)) {
            e.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 120, 0, false, true, true));
            e.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 160, 0, false, true, true));
            e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0, false, true, true));
            e.setRotation(RND.nextFloat() * 360f - 180f, RND.nextFloat() * 60f - 30f);
            e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0, dust(0xFFFFFF, 1.5f));
            e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0, dust(0xD0103C, 2f));
        }
    }

    // ================================================================ 5 Illegal Operation

    private void illegalOperation(Player p) {
        if (!ready(p, 5)) return;
        World w = p.getWorld();
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        double dmg = v(5, "damage", DMG[4]);
        Set<UUID> hit = new HashSet<>();
        w.playSound(eye, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.5f, 1.2f);
        for (double d = 1; d <= 30; d += 0.5) {
            Location pt = eye.clone().add(dir.clone().multiply(d)).subtract(0, 0.3, 0);
            if (!pt.getBlock().isPassable()) {
                w.spawnParticle(Particle.EXPLOSION, pt, 1, 0, 0, 0, 0);
                break;
            }
            w.spawnParticle(Particle.DUST, pt, 2, 0.05, 0.05, 0.05, 0, dust(RND.nextBoolean() ? 0xFFFFFF : 0xFFA0A0, 1.8f));
            if (((int) (d * 2)) % 4 == 0) w.spawnParticle(Particle.DUST, pt, 3, 0.3, 0.3, 0.3, 0, dust(0xFF2020, 1.4f));
            for (LivingEntity e : pt.getNearbyLivingEntities(1.3)) {
                if (!validTarget(e, p) || !hit.add(e.getUniqueId())) continue;
                hurt(e, dmg, p);
                e.setVelocity(dir.clone().multiply(0.6).setY(0.2));
                w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 30, 0.4, 0.7, 0.4, 0, dust(0xFFFFFF, 2f));
                w.playSound(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.6f);
            }
        }
    }

    // ================================================================ 6 Disk Failure

    private void diskFailure(Player p) {
        if (!ready(p, 6)) return;
        World w = p.getWorld();
        final Location c = p.getLocation().clone();
        final double max = v(6, "radius", RAD[5]);
        final double dmg = v(6, "damage", DMG[5]);
        final Set<UUID> hit = new HashSet<>();
        w.playSound(c, Sound.BLOCK_ANVIL_LAND, 1.5f, 0.5f);
        w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.8f);
        new BukkitRunnable() {
            double r = 0;

            @Override
            public void run() {
                r += 0.9;
                if (r > max) {
                    cancel();
                    return;
                }
                ring(w, c, r, (int) (r * 8) + 12, 0x8A1010, 2f);
                ring(w, c, Math.max(0.5, r - 1.2), (int) (r * 6) + 8, 0xFF3B3B, 1.4f);
                for (LivingEntity e : targets(c, r + 0.9, p)) {
                    if (!hit.add(e.getUniqueId())) continue;
                    hurt(e, dmg, p);
                    Vector away = e.getLocation().toVector().subtract(c.toVector()).setY(0);
                    if (away.lengthSquared() < 0.01) away = new Vector(RND.nextDouble() - 0.5, 0, RND.nextDouble() - 0.5);
                    e.setVelocity(away.normalize().multiply(1.4).setY(0.7));
                    w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 25, 0.4, 0.7, 0.4, 0, dust(0xFF1010, 2f));
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ================================================================ 7 Registry Override

    private void registryOverride(Player p) {
        if (!ready(p, 7)) return;
        int ticks = (int) (v(7, "seconds", 12) * 20);
        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, 1, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, ticks, 1, false, true, true));
        p.setFireTicks(0);
        World w = p.getWorld();
        Location c = p.getLocation().add(0, 1, 0);
        w.playSound(c, Sound.BLOCK_BEACON_POWER_SELECT, 1.5f, 1.4f);
        w.playSound(c, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1.2f, 1.2f);
        w.spawnParticle(Particle.DUST, c, 60, 0.6, 1.0, 0.6, 0, dust(0xFFD13B, 2f));
        w.spawnParticle(Particle.DUST, c, 30, 0.6, 1.0, 0.6, 0, dust(0xFFFFFF, 1.6f));
        for (int y = 0; y < 14; y++) {
            w.spawnParticle(Particle.DUST, p.getLocation().add(0, y * 0.3, 0), 6, 0.4, 0.05, 0.4, 0, dust(0xFFD13B, 1.5f));
        }
    }

    // ================================================================ 8 Protection Fault

    private void protectionFault(Player p) {
        if (!ready(p, 8)) return;
        int ticks = (int) (v(8, "seconds", 10) * 20);
        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, ticks, 3, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, ticks, 1, false, true, true));
        World w = p.getWorld();
        Location c = p.getLocation();
        double rad = v(8, "radius", RAD[7]);
        w.playSound(c, Sound.ITEM_TOTEM_USE, 1f, 0.8f);
        w.playSound(c, Sound.ITEM_SHIELD_BLOCK, 1.5f, 0.6f);
        for (double r = 1; r <= rad; r += 1) ring(w, c, r, 24, 0xFFFFFF, 1.6f);
        for (LivingEntity e : targets(c, rad, p)) {
            Vector away = e.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = new Vector(RND.nextDouble() - 0.5, 0, RND.nextDouble() - 0.5);
            e.setVelocity(away.normalize().multiply(1.3).setY(0.4));
        }
    }
}
