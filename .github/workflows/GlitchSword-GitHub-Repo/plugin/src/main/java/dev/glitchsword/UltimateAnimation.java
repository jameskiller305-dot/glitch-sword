package dev.glitchsword;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

/**
 * The Red Screen ultimate as a cinematic.
 *
 * The caster is taken out of their body: their screen becomes a camera that starts low in front of
 * a copy of them (in their own skin) and slowly orbits and climbs. The copy lifts the Glitch Sword
 * into the air and it starts switching between Glitched and Corrupted mode, slowly at first and
 * then faster and faster while the camera shakes, the sky flickers and the ground corrupts. On the
 * last frames the whole screen turns into a red screen, then everything snaps back to normal.
 * The hotbar and the rest of the HUD are hidden for the whole thing (spectator camera).
 */
public final class UltimateAnimation {

    private static final Random RND = new Random();
    private static final Material[] GLITCH_BLOCKS = {
            Material.BLACK_CONCRETE, Material.RED_CONCRETE, Material.RED_STAINED_GLASS,
            Material.NETHER_WART_BLOCK, Material.RED_NETHER_BRICKS, Material.BLACK_STAINED_GLASS,
            Material.BLACK_CONCRETE, Material.OBSIDIAN, Material.RED_TERRACOTTA, Material.MAGMA_BLOCK};
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    private final GlitchSwordPlugin plugin;
    private final Player caster;
    private final double radius;
    private final int total;
    private final Location origin;
    private final Set<Player> viewers = new HashSet<>();
    private final Map<Location, BlockData> touched = new HashMap<>();

    private Cutscene cutscene;
    private boolean overlayOn = false;
    private int lastBsod = -1;
    private Mannequin body;
    private ItemDisplay blade;
    private ItemDisplay screen;
    private int screenStage = 0;
    private int mode;
    private int switchTimer = 0;
    private double punch = 0;
    private final List<double[]> rings = new ArrayList<>();   // {age, rgb}
    private boolean roomOn = false;
    private boolean started = false;
    private boolean done = false;

    public UltimateAnimation(GlitchSwordPlugin plugin, Player caster, double radius, int total) {
        this.plugin = plugin;
        this.caster = caster;
        this.radius = radius;
        this.total = total;
        this.origin = caster.getLocation().clone();
    }

    // ================================================================ start

    private void start() {
        started = true;
        World w = origin.getWorld();
        for (Player v : w.getPlayers()) {
            if (v.getLocation().distance(origin) <= radius + 28) viewers.add(v);
        }

        ItemStack held = caster.getInventory().getItemInMainHand();
        mode = Items.isGlitchSword(held) ? Items.mode(held) : 0;

        // the caster's screen becomes the camera (this is what hides the hotbar and the HUD)
        Vector front = front();
        Location cam0 = origin.clone().add(front.clone().multiply(6.0)).add(0, 0.7, 0);
        cam0.setDirection(origin.clone().add(0, 1.3, 0).toVector().subtract(cam0.toVector()));
        cutscene = Cutscene.begin(caster, cam0);
        if (cutscene == null) {
            // could not take the camera (e.g. already a spectator): fall back to hiding the real body
            caster.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, total + 10, 0, false, false, false));
            sendEquipment(true);
        } else if (plugin.hasPack(caster)) {
            cutscene.overlay(Items.overlay("cine_bars"));
            overlayOn = true;
        }

        // a copy wearing the caster's skin, holding the sword
        Location at = origin.clone();
        body = w.spawn(at, Mannequin.class, e -> {
            e.setProfile(ResolvableProfile.resolvableProfile().name(caster.getName()).uuid(caster.getUniqueId()).build());
            e.setDescription(null);
            e.setImmovable(true);
            e.setGravity(false);
            e.setInvulnerable(true);
            e.setSilent(true);
            e.setPersistent(false);
        });
        EntityEquipment eq = body.getEquipment();
        if (eq != null) eq.setItemInMainHand(Items.sword(mode));

        // the glitch projection of the sword, lifted overhead
        blade = w.spawn(at.clone().add(0, 2.4, 0), ItemDisplay.class, e -> {
            e.setItemStack(swordItem(mode));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            e.setBillboard(Display.Billboard.CENTER);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(2.0f);
            e.setPersistent(false);
            e.setTeleportDuration(1);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(2.4f, 2.4f, 2.4f), new AxisAngle4f()));
        });
        w.playSound(at, Sound.BLOCK_BEACON_ACTIVATE, 2f, 0.5f);
        switchTimer = 6;
        if (caster.isOnline()) {
            caster.showTitle(net.kyori.adventure.title.Title.title(
                    net.kyori.adventure.text.Component.text("RED SCREEN", net.kyori.adventure.text.format.TextColor.color(0xFF3B3B)),
                    net.kyori.adventure.text.Component.text("The Last of the Corrupted Code", net.kyori.adventure.text.format.TextColor.color(0xA88A8A)),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofMillis(2200), java.time.Duration.ofMillis(500))));
        }
    }

    private Vector front() {
        Vector v = origin.getDirection().setY(0);
        if (v.lengthSquared() < 0.01) return new Vector(0, 0, 1);
        return v.normalize();
    }

    private ItemStack screenItem(int stage) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.setItemModel(NamespacedKey.fromString("glitchsword:red_screen_" + stage));
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack swordItem(int m) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.setItemModel(NamespacedKey.fromString("glitchsword:" + (m == 0 ? "glitch_sword" : "glitch_sword_deleted")));
        it.setItemMeta(meta);
        return it;
    }

    private void sendEquipment(boolean hide) {
        EntityEquipment eq = caster.getEquipment();
        for (Player v : caster.getTrackedBy()) {
            for (EquipmentSlot s : SLOTS) {
                v.sendEquipmentChange(caster, s, hide || eq == null ? new ItemStack(Material.AIR) : eq.getItem(s));
            }
        }
    }

    // ================================================================ per tick

    private static double smooth(double x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** Called every tick for t = 1 .. total-1. */
    public void tick(int t) {
        if (done) return;
        if (!started) start();
        double f = t / (double) total;           // 0..1 glitch intensity
        World w = origin.getWorld();
        if (cutscene != null) cutscene.keepAlive();

        // --- the copy floats up and jitters harder and harder
        double rise = smooth(t / 40.0) * 1.2;
        double jit = f * f * 0.6;
        Location l = origin.clone().add((RND.nextDouble() - 0.5) * jit, rise + (RND.nextDouble() - 0.5) * jit * 0.5,
                (RND.nextDouble() - 0.5) * jit);
        l.setYaw(RND.nextDouble() < Math.max(0, f - 0.5) * 0.9 ? RND.nextFloat() * 360f : origin.getYaw());
        l.setPitch(0f);
        body.teleport(l);
        body.setInvisible(RND.nextDouble() < f * 0.3);

        // --- the sword rises out of the hand to above the head, then hovers
        double lift = smooth((f - 0.08) / 0.17);
        EntityEquipment eq = body.getEquipment();
        if (eq != null && lift > 0.05) eq.setItemInMainHand(new ItemStack(Material.AIR));
        Location ml = l.clone().add(0, 1.0 + lift * 1.5 + Math.sin(t * 0.3) * 0.1 * lift, 0)
                .add((RND.nextDouble() - 0.5) * jit * 1.5, (RND.nextDouble() - 0.5) * jit * 1.5, (RND.nextDouble() - 0.5) * jit * 1.5);
        blade.teleport(ml);
        punch *= 0.8;
        float base = (float) (1.2 + lift * 1.4 + punch * 1.2);
        float sx = RND.nextDouble() < f * 0.35 ? base * (0.3f + RND.nextFloat() * 2f) : base;
        blade.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                new Vector3f(sx, base, base), new AxisAngle4f()));
        blade.setVisibleByDefault(!(RND.nextDouble() < Math.max(0, f - 0.6) * 0.3));

        // --- the sword switches modes, slower first, then faster and faster
        if (f >= 0.18) {
            switchTimer--;
            if (switchTimer <= 0) {
                switchMode(ml);
                double g = Math.min(1.0, (f - 0.18) / 0.72);
                switchTimer = f > 0.9 ? 1 : Math.max(1, (int) Math.round(16 * Math.pow(1 - g, 1.6)));
            }
        }

        // --- camera
        if (cutscene != null) moveCamera(t, f, l, lift);

        // --- the giant error screen appears above the battlefield and fills with text, then breaks
        if (f >= 0.18) {
            if (screen == null) {
                Location sl = origin.clone().add(0, 17, 0);
                screen = w.spawn(sl, ItemDisplay.class, e -> {
                    e.setItemStack(screenItem(1));
                    e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                    e.setBillboard(Display.Billboard.CENTER);
                    e.setBrightness(new Display.Brightness(15, 15));
                    e.setViewRange(4.0f);
                    e.setPersistent(false);
                    e.setTeleportDuration(1);
                    e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                            new Vector3f(12f, 12f, 1f), new AxisAngle4f()));
                });
                w.playSound(origin, Sound.BLOCK_END_PORTAL_SPAWN, 2f, 0.5f);
            }
            int stage = f < 0.4 ? 1 : f < 0.65 ? 2 : f < 0.9 ? 3 : 4;
            if (stage != screenStage) {
                screenStage = stage;
                screen.setItemStack(screenItem(stage));
                w.playSound(origin, Sound.BLOCK_NOTE_BLOCK_BIT, 2f, 0.5f);
            }
            double sh = f > 0.65 ? (f - 0.65) * 1.6 : 0;
            screen.teleport(origin.clone().add((RND.nextDouble() - 0.5) * sh, 17 + (RND.nextDouble() - 0.5) * sh, (RND.nextDouble() - 0.5) * sh));
        }

        // --- ground sigil, rising beam and shockwave rings
        double sig = 2.2 + f * 2.2;
        for (int k = 0; k < 28; k++) {
            double a = k * Math.PI * 2 / 28 + t * (0.05 + f * 0.25);
            w.spawnParticle(Particle.DUST, origin.clone().add(Math.cos(a) * sig, 0.12, Math.sin(a) * sig), 1, 0, 0, 0, 0,
                    new Particle.DustOptions(Color.fromRGB(mode == 0 ? 0xFF3030 : 0xFFA0A0), 1.5f));
            if (k % 7 == 0) {
                for (double rr = 0.3; rr < sig; rr += 0.5) {
                    w.spawnParticle(Particle.DUST, origin.clone().add(Math.cos(a) * rr, 0.12, Math.sin(a) * rr), 1, 0, 0, 0, 0,
                            new Particle.DustOptions(Color.fromRGB(0xFF9A3B), 1.0f));
                }
            }
        }
        int beamTop = 6 + (int) (f * 10);
        for (int y = 0; y < beamTop; y++) {
            if (RND.nextDouble() < 0.35 + f * 0.4) {
                w.spawnParticle(Particle.DUST, l.clone().add((RND.nextDouble() - 0.5) * 0.5, 2 + y, (RND.nextDouble() - 0.5) * 0.5),
                        1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(RND.nextBoolean() ? 0xFFFFFF : (mode == 0 ? 0xFF4040 : 0xFFB0B0)), 1.8f));
            }
        }
        Iterator<double[]> rit = rings.iterator();
        while (rit.hasNext()) {
            double[] ring = rit.next();
            ring[0] += 1;
            double rad = ring[0] * 1.1;
            if (ring[0] > 12) {
                rit.remove();
                continue;
            }
            for (int k = 0; k < 36; k++) {
                double a = k * Math.PI * 2 / 36;
                w.spawnParticle(Particle.DUST, ml.clone().add(Math.cos(a) * rad, 0, Math.sin(a) * rad), 1, 0, 0, 0, 0,
                        new Particle.DustOptions(Color.fromRGB((int) ring[1]), 2.2f));
            }
        }

        // --- energy around the copy
        for (int i = 0; i < 4 + (int) (f * 14); i++) {
            double ang = RND.nextDouble() * Math.PI * 2;
            double rr = 0.6 + RND.nextDouble() * (1.0 + f * 2.5);
            int rgb = switch (RND.nextInt(5)) {
                case 0 -> 0xB00000;
                case 1 -> 0x050510;
                case 2 -> 0x600000;
                case 3 -> 0xFF9A3B;
                default -> 0xFF1FB4;
            };
            w.spawnParticle(Particle.DUST, l.clone().add(Math.cos(ang) * rr, RND.nextDouble() * 3, Math.sin(ang) * rr),
                    1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(rgb), 1.6f + RND.nextFloat() * 1.5f));
        }
        if (t % 4 == 0) w.playSound(l, Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, 0.5f + RND.nextFloat() * 1.5f);
        if (t % 10 == 0) w.playSound(l, Sound.ENTITY_WARDEN_HEARTBEAT, 2f, 0.5f + (float) f);

        // --- keep the real player's gear hidden when the camera could not be used
        if (cutscene == null && t % 10 == 0) sendEquipment(true);

        // --- the world around them glitches
        if (t % 2 == 0) glitchBlocks(f);

        // --- the sky flickers for everyone nearby
        if (t % Math.max(3, 12 - (int) (f * 9)) == 0) {
            long[] times = {18000, 13500, 12300, 22000, 12700};
            long pick = times[RND.nextInt(times.length)];
            for (Player v : viewers) v.setPlayerTime(pick, false);
        } else if (t % 8 == 4) {
            long timeBase = (long) (6000 + 6700 * Math.min(1.0, f * 3.0));
            for (Player v : viewers) v.setPlayerTime(timeBase, false);
        }

        // --- the last half second: the screen turns into a real red screen
        if (cutscene != null && t >= total - 10) {
            if (plugin.hasPack(caster)) {
                int pick = (t % 2 == 0 && t < total - 3) ? 5 : 4;      // 5 = glitched, 4 = 100%
                if (pick != lastBsod || t % 4 == 0) {
                    cutscene.overlay(Items.overlay(pick == 5 ? "rsod_g1" : "rsod_4"));
                    lastBsod = pick;
                    overlayOn = true;
                }
            } else {
                if (!roomOn) {
                    cutscene.redRoom();
                    roomOn = true;
                    caster.showTitle(net.kyori.adventure.title.Title.title(
                            net.kyori.adventure.text.Component.text(":(", net.kyori.adventure.text.format.TextColor.color(0xFFFFFF)),
                            net.kyori.adventure.text.Component.text("Your world ran into a problem.", net.kyori.adventure.text.format.TextColor.color(0xFFFFFF)),
                            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(700), java.time.Duration.ZERO)));
                }
            }
        }
    }

    private void switchMode(Location at) {
        mode = 1 - mode;
        blade.setItemStack(swordItem(mode));
        body.swingMainHand();
        punch = 1.0;
        World w = at.getWorld();
        int rgb = mode == 0 ? 0xFF4040 : 0xFFB0B0;
        rings.add(new double[]{0, rgb});
        w.spawnParticle(Particle.DUST, at, 30, 0.6, 0.6, 0.6, 0, new Particle.DustOptions(Color.fromRGB(rgb), 2.4f));
        w.spawnParticle(Particle.DUST, at, 12, 0.9, 0.9, 0.9, 0, new Particle.DustOptions(Color.fromRGB(0xFFFFFF), 1.6f));
        w.playSound(at, Sound.BLOCK_BEACON_POWER_SELECT, 1.6f, mode == 0 ? 1.5f : 0.6f);
        if (caster.isOnline()) {
            caster.sendActionBar(Items.line(mode == 0 ? "CORRUPTED" : "DELETED", rgb));
        }
    }

    private void moveCamera(int t, double f, Location body, double lift) {
        World w = origin.getWorld();
        Vector fr = front();
        double baseAng = Math.atan2(fr.getZ(), fr.getX());
        double hold = Math.max(0, f - 0.08) / 0.92;
        double orbit = Math.toRadians(215) * smooth(hold / 0.88);
        double ang = baseAng + orbit;

        double dist;
        double height;
        if (f < 0.88) {
            double k = smooth(hold / 0.88);
            dist = lerp(6.0, 3.1, k);
            height = lerp(0.5, 2.3, k);
        } else {                                   // whip back out for the finale
            double k = smooth((f - 0.88) / 0.12);
            dist = lerp(3.1, 9.0, k);
            height = lerp(2.3, 5.0, k);
        }

        Location focus = body.clone().add(0, 1.3 + lift * 1.3 * smooth((f - 0.2) / 0.3) + 6.5 * smooth((f - 0.35) / 0.4), 0);
        Vector off = new Vector(Math.cos(ang) * dist, height - 1.3, Math.sin(ang) * dist);
        double len = off.length();
        Vector dir = off.clone().normalize();
        // do not film through walls
        RayTraceResult hit = w.rayTraceBlocks(focus, dir, len, FluidCollisionMode.NEVER, true);
        if (hit != null) {
            double d = Math.max(1.2, hit.getHitPosition().distance(focus.toVector()) - 0.3);
            off = dir.clone().multiply(Math.min(d, len));
        }
        Location cam = focus.clone().add(off);

        // shake: grows with the glitch and punches on every mode switch
        double shake = f * f * 0.22 + punch * 0.18;
        cam.add((RND.nextDouble() - 0.5) * shake, (RND.nextDouble() - 0.5) * shake, (RND.nextDouble() - 0.5) * shake);
        cam.setDirection(focus.toVector().subtract(cam.toVector()));
        cam.setYaw(cam.getYaw() + (float) ((RND.nextDouble() - 0.5) * (f * 5 + punch * 6)));
        cam.setPitch(cam.getPitch() + (float) ((RND.nextDouble() - 0.5) * (f * 3 + punch * 4)));
        cutscene.move(cam);
    }

    // ================================================================ world

    private void glitchBlocks(double f) {
        // un-glitch some of the old ones so the field "crawls"
        if (touched.size() > 500) {
            Iterator<Map.Entry<Location, BlockData>> it = touched.entrySet().iterator();
            for (int i = 0; i < 80 && it.hasNext(); i++) {
                Map.Entry<Location, BlockData> en = it.next();
                for (Player v : viewers) v.sendBlockChange(en.getKey(), en.getValue());
                it.remove();
            }
        }
        World w = origin.getWorld();
        int count = 8 + (int) (f * 60);
        for (int i = 0; i < count; i++) {
            double ang = RND.nextDouble() * Math.PI * 2;
            double rr = Math.sqrt(RND.nextDouble()) * radius * (0.3 + f * 0.7);
            int x = (int) Math.floor(origin.getX() + Math.cos(ang) * rr);
            int z = (int) Math.floor(origin.getZ() + Math.sin(ang) * rr);
            for (int y = origin.getBlockY() + 3; y >= origin.getBlockY() - 6; y--) {
                Block b = w.getBlockAt(x, y, z);
                if (!b.isPassable() && !b.isLiquid() && b.getType() != Material.BARRIER) {
                    Location key = b.getLocation();
                    touched.putIfAbsent(key, b.getBlockData());
                    BlockData fake = GLITCH_BLOCKS[RND.nextInt(GLITCH_BLOCKS.length)].createBlockData();
                    for (Player v : viewers) v.sendBlockChange(key, fake);
                    break;
                }
            }
        }
    }

    /** Snap back: everything returns to normal at once. Safe to call more than once. */
    public void finish() {
        if (done) return;
        done = true;
        if (!started) return;
        World w = origin.getWorld();
        for (Map.Entry<Location, BlockData> en : touched.entrySet()) {
            for (Player v : viewers) v.sendBlockChange(en.getKey(), en.getValue());
        }
        touched.clear();
        for (Player v : viewers) {
            if (v.isOnline()) v.resetPlayerTime();
        }
        Location at = body != null && body.isValid() ? body.getLocation() : origin;
        if (body != null) body.remove();
        if (blade != null) blade.remove();
        if (screen != null) screen.remove();
        if (cutscene != null) {
            cutscene.release();            // gives back game mode, position and the normal HUD
        } else if (caster.isOnline()) {
            caster.removePotionEffect(PotionEffectType.INVISIBILITY);
            sendEquipment(false);
        }
        w.spawnParticle(Particle.EXPLOSION_EMITTER, at.clone().add(0, 1.5, 0), 3, 0.3, 0.3, 0.3, 0);
        w.spawnParticle(Particle.DUST, at.clone().add(0, 1.5, 0), 250, 1.2, 1.5, 1.2, 0,
                new Particle.DustOptions(Color.fromRGB(0xFFFFFF), 2.5f));
        w.playSound(at, Sound.BLOCK_BEACON_DEACTIVATE, 2f, 1.6f);
    }
}
