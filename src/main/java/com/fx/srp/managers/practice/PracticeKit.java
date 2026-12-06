package com.fx.srp.managers.practice;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionData;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Typical speedrun loadouts for each part of a run. */
@AllArgsConstructor
public enum PracticeKit {
    PORTAL("portal building: water bucket, flint and steel, blocks, gravel and a door for ravines"),
    BASTION("bastion routing: gold helmet, iron tools, blocks"),
    FORTRESS("blaze fight: iron sword, fire resistance, pearls, blocks"),
    STRONGHOLD("stronghold: 12 eyes, pearls, water bucket, tools"),
    BLIND("blind travel: gold helmet, 12 eyes, obsidian, flint and steel, pearls"),
    END("dragon fight: beds, bow, pearls, water bucket");

    private static final Set<Material> GOLD_ARMOR = EnumSet.of(Material.GOLDEN_HELMET, Material.GOLDEN_CHESTPLATE,
            Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS);

    @Getter private final String description;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<PracticeKit> byId(String id) {
        return Arrays.stream(values()).filter(kit -> kit.id().equalsIgnoreCase(id)).findFirst();
    }

    /** Replaces the player's inventory with this kit and tops up health and food. */
    public void give(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(null);
        inventory.setItemInOffHand(null);
        items().forEach(inventory::addItem);
        if (this == BASTION || this == FORTRESS || this == BLIND) inventory.setHelmet(new ItemStack(Material.GOLDEN_HELMET));
        AttributeInstance maxHealth = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        player.setHealth(maxHealth != null ? maxHealth.getValue() : 20.0);
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setFireTicks(0);
    }

    /** What {@link #goldHelmet} did. */
    public enum Helmet { ALREADY_GOLD, PUT_ON, OLD_IN_ENDER_CHEST, NO_ROOM }

    /** Gives a gold helmet to a player wearing no gold, keeping any old helmet and never dropping it. */
    public static Helmet goldHelmet(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (ItemStack armor : inventory.getArmorContents()) {
            if (armor != null && GOLD_ARMOR.contains(armor.getType())) return Helmet.ALREADY_GOLD;
        }
        ItemStack old = inventory.getHelmet();
        Helmet result = Helmet.PUT_ON;
        if (old != null && !old.getType().isAir()) {
            if (inventory.firstEmpty() != -1) {
                inventory.addItem(old);
            } else if (player.getEnderChest().firstEmpty() != -1) {
                player.getEnderChest().addItem(old);
                result = Helmet.OLD_IN_ENDER_CHEST;
            } else {
                return Helmet.NO_ROOM;
            }
        }
        inventory.setHelmet(new ItemStack(Material.GOLDEN_HELMET));
        return result;
    }

    private List<ItemStack> items() {
        List<ItemStack> items = new ArrayList<>();
        switch (this) {
            case PORTAL:
                add(items, Material.STONE_PICKAXE, 1);
                add(items, Material.IRON_AXE, 1);
                add(items, Material.STONE_SHOVEL, 1);
                add(items, Material.WATER_BUCKET, 1);
                add(items, Material.FLINT_AND_STEEL, 1);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.DIRT, 32);
                add(items, Material.GRAVEL, 16);
                add(items, Material.OAK_DOOR, 1);
                add(items, Material.OAK_PLANKS, 16);
                add(items, Material.CRAFTING_TABLE, 1);
                add(items, Material.BREAD, 16);
                break;
            case BASTION:
                add(items, Material.IRON_PICKAXE, 1);
                add(items, Material.IRON_AXE, 1);
                add(items, Material.IRON_SHOVEL, 1);
                add(items, Material.FLINT_AND_STEEL, 1);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.OAK_PLANKS, 16);
                add(items, Material.CRAFTING_TABLE, 1);
                add(items, Material.COOKED_PORKCHOP, 16);
                break;
            case FORTRESS:
                add(items, Material.IRON_SWORD, 1);
                add(items, Material.IRON_PICKAXE, 1);
                add(items, Material.IRON_AXE, 1);
                add(items, Material.FLINT_AND_STEEL, 1);
                items.add(fireResistance());
                add(items, Material.ENDER_PEARL, 8);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.CRAFTING_TABLE, 1);
                add(items, Material.COOKED_PORKCHOP, 16);
                break;
            case STRONGHOLD:
                add(items, Material.ENDER_EYE, 12);
                add(items, Material.ENDER_PEARL, 8);
                add(items, Material.IRON_PICKAXE, 1);
                add(items, Material.IRON_SWORD, 1);
                add(items, Material.IRON_SHOVEL, 1);
                add(items, Material.IRON_AXE, 1);
                add(items, Material.WATER_BUCKET, 1);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.CRAFTING_TABLE, 1);
                add(items, Material.COOKED_PORKCHOP, 16);
                break;
            case BLIND:
                add(items, Material.ENDER_EYE, 12);
                add(items, Material.ENDER_PEARL, 10);
                add(items, Material.OBSIDIAN, 12);
                add(items, Material.FLINT_AND_STEEL, 1);
                add(items, Material.IRON_PICKAXE, 1);
                add(items, Material.IRON_AXE, 1);
                add(items, Material.IRON_SHOVEL, 1);
                items.add(fireResistance());
                add(items, Material.WATER_BUCKET, 1);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.CRAFTING_TABLE, 1);
                add(items, Material.COOKED_PORKCHOP, 16);
                break;
            case END:
                add(items, Material.IRON_SWORD, 1);
                add(items, Material.BOW, 1);
                add(items, Material.ARROW, 32);
                add(items, Material.WHITE_BED, 7);
                add(items, Material.ENDER_PEARL, 8);
                add(items, Material.WATER_BUCKET, 1);
                add(items, Material.IRON_PICKAXE, 1);
                add(items, Material.COBBLESTONE, 64);
                add(items, Material.COOKED_PORKCHOP, 16);
                break;
            default:
                break;
        }
        return items;
    }

    private static void add(List<ItemStack> items, Material material, int amount) {
        items.add(new ItemStack(material, amount));
    }

    private static ItemStack fireResistance() {
        ItemStack potion = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) potion.getItemMeta();
        if (meta != null) {
            meta.setBasePotionData(new PotionData(PotionType.FIRE_RESISTANCE));
            potion.setItemMeta(meta);
        }
        return potion;
    }
}
