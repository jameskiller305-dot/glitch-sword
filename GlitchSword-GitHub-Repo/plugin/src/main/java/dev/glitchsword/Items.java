package dev.glitchsword;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemRarity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/** Builds and identifies every custom item (Glitch Sword + 8 Glitched Fragments). */
public final class Items {
    private Items() {}

    public static NamespacedKey KEY_ID;
    public static NamespacedKey KEY_MODE;
    public static NamespacedKey KEY_HITS;

    public static final int COLOR_CORRUPTED = 0xFF4040;
    public static final int COLOR_DELETED = 0xFFB0B0;

    public static final int[] FRAG_COLORS = {
            0xFF3B3B, 0xFF7A3B, 0xFF3B8A, 0xD0103C, 0xFFA0A0, 0x8A1010, 0xFFD13B, 0xFFFFFF};
    public static final String[] FRAG_NAMES = {
            "Exception", "Violation", "Page Fault", "Opcode", "Illegal Op", "Disk", "Registry", "Protection"};
    public static final String[] FRAG_LORE = {
            "A fatal exception, caught by nothing. It is still falling.",
            "It reached into memory that was never its own.",
            "The page it needed was never on disk. Reality went looking anyway.",
            "An instruction no machine was ever built to understand.",
            "It did exactly what it was told, and that was the problem.",
            "The last sector, spinning alone after everything else stopped.",
            "A key in the registry that deletes whatever reads it.",
            "General protection failed. Nothing is left that can be protected."};

    public static void init(Plugin plugin) {
        KEY_ID = new NamespacedKey(plugin, "item_id");
        KEY_MODE = new NamespacedKey(plugin, "sword_mode");
        KEY_HITS = new NamespacedKey(plugin, "sword_hits");
    }

    private static NamespacedKey model(String path) {
        return NamespacedKey.fromString("glitchsword:" + path);
    }

    public static Component line(String text, int rgb) {
        return Component.text(text, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false);
    }

    public static Component line(String text, int rgb, TextDecoration deco) {
        return line(text, rgb).decoration(deco, true);
    }

    // ------------------------------------------------------------------ sword

    public static ItemStack sword(int mode) {
        ItemStack it = new ItemStack(Material.NETHERITE_SWORD);
        applySword(it, mode);
        return it;
    }

    /** (Re)applies name, lore and model for the given mode while keeping damage/enchants. mode 0 = Corrupted, 1 = Deleted. */
    public static void applySword(ItemStack it, int mode) {
        ItemMeta m = it.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        pdc.set(KEY_ID, PersistentDataType.STRING, "glitch_sword");
        pdc.set(KEY_MODE, PersistentDataType.INTEGER, mode);
        m.setItemModel(model(mode == 0 ? "glitch_sword" : "glitch_sword_deleted"));
        m.setRarity(ItemRarity.EPIC);
        m.setEnchantmentGlintOverride(false);
        int color = mode == 0 ? COLOR_CORRUPTED : COLOR_DELETED;
        m.displayName(line("Glitch Sword", color));
        List<Component> lore = new ArrayList<>();
        lore.add(line("The Last of the Corrupted Code", 0xA88A8A, TextDecoration.ITALIC));
        lore.add(line("It is not a weapon of errors. It is the error itself.", 0x8A6A6A, TextDecoration.ITALIC));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("Mode: " + (mode == 0 ? "Corrupted" : "Deleted"), color));
        lore.add(line("[F] Switch mode", 0x997777));
        lore.add(line("[Right-click] Ability 1  [Shift+Right-click] Ability 2", 0x997777));
        lore.add(line("[Q] Ultimate: Red Screen of Death (needs full charge)", 0x997777));
        lore.add(line(" ", 0xFFFFFF));
        if (mode == 0) {
            lore.add(line("Codebreaker", 0xFF7A7A));
            lore.add(line("Data Collapse", 0xFF7A7A));
            lore.add(line("Passive: Fatal Error", 0xFF3B3B));
        } else {
            lore.add(line("File Not Found", 0xFFD0D0));
            lore.add(line("System Overwrite", 0xFFD0D0));
            lore.add(line("Passive: Corrupted Data", 0xFFFFFF));
        }
        m.lore(lore);
        it.setItemMeta(m);
    }

    public static boolean isGlitchSword(ItemStack it) {
        if (it == null || it.getType() != Material.NETHERITE_SWORD || !it.hasItemMeta()) return false;
        return "glitch_sword".equals(it.getItemMeta().getPersistentDataContainer().get(KEY_ID, PersistentDataType.STRING));
    }

    public static int mode(ItemStack it) {
        Integer v = it.getItemMeta().getPersistentDataContainer().get(KEY_MODE, PersistentDataType.INTEGER);
        return v == null ? 0 : v;
    }

    // -------------------------------------------------------------- fragments

    /** n = 1..8 */
    public static ItemStack fragment(int n) {
        ItemStack it = new ItemStack(Material.NETHERITE_SCRAP);
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(KEY_ID, PersistentDataType.STRING, "sfragment_" + n);
        m.setItemModel(model("fragment_" + n));
        m.setRarity(ItemRarity.EPIC);
        m.setEnchantmentGlintOverride(false);
        int c = FRAG_COLORS[n - 1];
        m.displayName(line("Glitched Fragment", c));
        List<Component> lore = new ArrayList<>();
        lore.add(line("Fragment " + n + " of 8  -  " + FRAG_NAMES[n - 1], 0xA88A8A));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("A corrupted piece of reality.", 0xFFD8D8, TextDecoration.ITALIC));
        lore.add(line(FRAG_LORE[n - 1], 0xA88A8A, TextDecoration.ITALIC));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("Carries the power of the original system failure.", 0xFF7A7A));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("[Right-click] " + FragmentAbilities.NAMES[n - 1], c));
        lore.add(line(FragmentAbilities.DESCS[n - 1], 0xA88A8A));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("Four are needed at the Glitch Altar.", 0x997777));
        m.lore(lore);
        it.setItemMeta(m);
        return it;
    }

    /** @return 1..8 if the stack is a Glitched Fragment of the Sword, otherwise 0 */
    public static int fragmentOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return 0;
        String id = it.getItemMeta().getPersistentDataContainer().get(KEY_ID, PersistentDataType.STRING);
        if (id == null || !id.startsWith("sfragment_")) return 0;
        try {
            return Integer.parseInt(id.substring(10));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** True for any item created by this plugin. */
    public static boolean isCustom(ItemStack it) {
        return it != null && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(KEY_ID, PersistentDataType.STRING);
    }

    // ---------------------------------------------------------------- overlays

    /**
     * A helmet-slot item that makes the client draw glitchsword:misc/NAME across the whole screen.
     * It is only ever sent to one player as a fake equipment packet; it never enters an inventory.
     */
    public static ItemStack overlay(String name) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        EquippableComponent eq = m.getEquippable();
        eq.setSlot(EquipmentSlot.HEAD);
        eq.setCameraOverlay(NamespacedKey.fromString("glitchsword:misc/" + name));
        m.setEquippable(eq);
        it.setItemMeta(m);
        return it;
    }
}
