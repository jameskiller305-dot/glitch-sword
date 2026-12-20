package dev.glitchsword;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

/**
 * Takes over one player's screen for a cutscene.
 *
 * The player is switched to spectator mode and attached to an invisible camera entity, which is
 * what hides the hotbar, hearts, hand and crosshair. The plugin moves the camera around.
 * A full screen texture (needs the resource pack) can be shown on top through a "camera overlay",
 * or, without the pack, the camera can be put inside a solid red room with the error text floating in front of it.
 * When the cutscene ends the player gets their game mode and position back.
 */
public final class Cutscene {

    /** The client needs a moment to learn about the camera entity before it can be attached. */
    private static final int ATTACH_DELAY = 3;
    private static final Map<UUID, Cutscene> ACTIVE = new HashMap<>();
    private static Plugin plugin;

    private final Player player;
    private final GameMode previousMode;
    private final Location origin;
    private ItemDisplay camera;
    private BlockDisplay room;
    private TextDisplay faceText;
    private TextDisplay bodyText;
    private int age = 0;
    private boolean released = false;

    private Cutscene(Player player) {
        this.player = player;
        this.previousMode = player.getGameMode();
        this.origin = player.getLocation().clone();
    }

    public static void init(Plugin p) {
        plugin = p;
    }

    /** @return the cutscene, or null if the player cannot be taken over right now. */
    public static Cutscene begin(Player p, Location cameraAt) {
        if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return null;
        if (ACTIVE.containsKey(p.getUniqueId())) return null;
        Cutscene c = new Cutscene(p);
        c.camera = cameraAt.getWorld().spawn(cameraAt, ItemDisplay.class, e -> {
            e.setPersistent(false);
            e.setInvulnerable(true);
            e.setGravity(false);
            e.setTeleportDuration(2);
        });
        ACTIVE.put(p.getUniqueId(), c);
        p.setGameMode(GameMode.SPECTATOR);
        return c;
    }

    public static boolean isActive(Player p) {
        return ACTIVE.containsKey(p.getUniqueId());
    }

    public static void releaseAll() {
        for (Cutscene c : new ArrayList<>(ACTIVE.values())) c.release();
    }

    public Location origin() {
        return origin.clone();
    }

    /** Moves the camera. Yaw and pitch of the location are what the player looks along. */
    public void move(Location l) {
        if (camera != null && camera.isValid()) camera.teleport(l);
        if (room != null && room.isValid()) room.teleport(l);
    }

    /** Call every tick: keeps the player in spectator mode and attached to the camera. */
    public void keepAlive() {
        if (released || !player.isOnline() || camera == null || !camera.isValid()) return;
        age++;
        if (player.getGameMode() != GameMode.SPECTATOR) player.setGameMode(GameMode.SPECTATOR);
        if (age < ATTACH_DELAY) return;
        Entity target = player.getSpectatorTarget();
        if (target == null || !target.equals(camera)) player.setSpectatorTarget(camera);
    }

    /** Shows a full-screen texture (an item with a camera overlay) to this player only. */
    public void overlay(ItemStack head) {
        if (released || !player.isOnline()) return;
        player.sendEquipmentChange(player, EquipmentSlot.HEAD, head);
    }

    /**
     * Fills the whole screen with solid Windows-98-red without needing the resource pack: the camera
     * sits inside an inside-out red cube that only this player can see.
     */
    public void redRoom() {
        if (room != null || released || camera == null || plugin == null) return;
        Location at = camera.getLocation();
        room = at.getWorld().spawn(at, BlockDisplay.class, e -> {
            e.setBlock(Material.RED_CONCRETE.createBlockData());
            e.setBrightness(new Display.Brightness(15, 15));
            e.setPersistent(false);
            e.setVisibleByDefault(false);
            e.setTransformation(new Transformation(new Vector3f(2f, 2f, 2f), new AxisAngle4f(),
                    new Vector3f(-4f, -4f, -4f), new AxisAngle4f()));
        });
        player.showEntity(plugin, room);
    }

    private TextDisplay textPlane(Location at, float scale, int lineWidth, Component text) {
        TextDisplay t = at.getWorld().spawn(at, TextDisplay.class, e -> {
            e.text(text);
            e.setBillboard(Display.Billboard.CENTER);
            e.setAlignment(TextDisplay.TextAlignment.LEFT);
            e.setLineWidth(lineWidth);
            e.setDefaultBackground(false);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(false);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setPersistent(false);
            e.setVisibleByDefault(false);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
        player.showEntity(plugin, t);
        return t;
    }

    /**
     * Draws a Windows-style red screen error as floating text in front of the (static) camera.
     * Used instead of the full-screen texture when the resource pack is missing. Call again to
     * update the percentage.
     */
    public void redScreenText(int percent) {
        if (released || camera == null || plugin == null) return;
        Component body = Component.text(
                "A fatal exception 0E has occurred at 0028:C0034B03 in VXD VMM(01) + 000A1F3C. "
                        + "The current application will be terminated.\n\n"
                        + "*  Press any key to terminate the current application.\n"
                        + "*  Press CTRL+ALT+DEL again to restart your world. You will lose any unsaved reality.\n\n"
                        + percent + "% complete\n\nStop code: RED_SCREEN_OF_DEATH",
                TextColor.color(0xFFFFFF));
        if (bodyText != null && bodyText.isValid()) {
            bodyText.text(body);
            return;
        }
        Location cam = camera.getLocation();
        Vector fwd = cam.getDirection().normalize();
        Vector right = fwd.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1.0e-4) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = right.clone().crossProduct(fwd).normalize();
        Location base = cam.clone().add(fwd.multiply(1.5));
        Location facePos = base.clone().add(right.clone().multiply(-0.95)).add(up.clone().multiply(0.6));
        Location bodyPos = base.clone().add(up.clone().multiply(-0.3));
        faceText = textPlane(facePos, 2.6f, 200, Component.text(":(", TextColor.color(0xFFFFFF)));
        bodyText = textPlane(bodyPos, 0.4f, 240, body);
    }

    public void release() {
        if (released) return;
        released = true;
        ACTIVE.remove(player.getUniqueId());
        if (player.isOnline()) {
            if (player.getGameMode() == GameMode.SPECTATOR) player.setSpectatorTarget(null);
            player.setGameMode(previousMode);
            player.teleport(origin);
            ItemStack helmet = player.getInventory().getHelmet();
            player.sendEquipmentChange(player, EquipmentSlot.HEAD, helmet == null ? new ItemStack(Material.AIR) : helmet);
        }
        if (room != null) room.remove();
        if (faceText != null) faceText.remove();
        if (bodyText != null) bodyText.remove();
        if (camera != null) camera.remove();
    }

    /** Register this once: gives a player back their game mode if they log out mid-cutscene. */
    public static final class Quit implements Listener {
        @EventHandler
        public void onQuit(PlayerQuitEvent e) {
            Cutscene c = ACTIVE.get(e.getPlayer().getUniqueId());
            if (c != null) c.release();
        }
    }
}
