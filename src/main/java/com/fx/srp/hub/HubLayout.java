package com.fx.srp.hub;

import com.fx.srp.managers.practice.PracticeFeature;
import org.bukkit.DyeColor;
import org.bukkit.block.BlockFace;
import org.bukkit.block.banner.Pattern;
import org.bukkit.block.banner.PatternType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The lobby hub's blocks, signs and labels, relative to its origin: +X is east, +Z is south, y 0 is the plaza floor.
 * Players arrive north of the plaza facing south, toward the welcome board, the fountain and the practice hall.
 */
final class HubLayout {

    /** The managed volume: anything inside it from the floor up that the layout doesn't place becomes air. */
    static final Pos MIN = new Pos(-21, -3, -21);
    static final Pos MAX = new Pos(34, 14, 21);

    private static final String BRICKS = "polished_blackstone_bricks";
    private static final String BLACKSTONE = "polished_blackstone";
    private static final String CHISELED = "chiseled_polished_blackstone";
    private static final String SLAB = "polished_blackstone_brick_slab[type=bottom]";
    private static final String STAIRS = "polished_blackstone_brick_stairs";
    private static final String POST = "polished_blackstone_brick_wall";
    private static final String QUARTZ = "smooth_quartz";
    private static final String PILLAR = "quartz_pillar";
    private static final String HEDGE = "oak_leaves[persistent=true]";
    private static final String LANTERN = "lantern";
    private static final String CLICK = "§7[ Click ]";
    private static final String HANGING = "lantern[hanging=true]";
    private static final int WEST = -1;
    private static final int EAST = 1;
    private static final int RECORD_ROW = 5;
    private static final int HALL_HALF = 15;

    /** A block position relative to the origin. */
    static final class Pos {
        final int x;
        final int y;
        final int z;

        Pos(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Pos && ((Pos) other).x == x && ((Pos) other).y == y && ((Pos) other).z == z;
        }

        @Override
        public int hashCode() {
            return Objects.hash(x, y, z);
        }
    }

    /** Where a wall sign hangs, and the way its text faces. */
    static final class Mount {
        final Pos pos;
        final BlockFace facing;

        Mount(int x, int y, int z, BlockFace facing) {
            this.pos = new Pos(x, y, z);
            this.facing = facing;
        }
    }

    /** A spot to stand, relative to the origin, facing {@code yaw}. */
    static final class Spot {
        final double x;
        final double y;
        final double z;
        final float yaw;

        Spot(double x, double y, double z, float yaw) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
        }
    }

    /** Floating text, shown by an invisible marker armor stand. */
    static final class Label {
        final Spot at;
        final String text;

        Label(double x, double y, double z, String text) {
            this.at = new Spot(x, y, z, 0);
            this.text = text;
        }
    }

    /** What a right-click on a sign does. */
    enum Action { NONE, SOLO, COOP, BATTLE, GUIDE, HELP, PRACTICE, PIEDAR, DRILL, RECORDS, PARKOUR }

    /** Every sign in the hub: what clicking it does, where it hangs, and what it says. */
    enum HubSign {
        WELCOME(Action.NONE, board(1, 3), "§6§lWelcome to", "§6§lSpeedRunPlus", "§fRace the", "§fEnder Dragon"),
        RUNS(Action.NONE, board(0, 3), "§a§lRuns", "§fSolo: just you", "§fCoop: a team", "§fBattle: 1v1"),
        PARTIES(Action.NONE, board(-1, 3), "§b§lParties", "§f/srp coop", "§frequest <name>", "§7or Coop booth"),
        MENU(Action.NONE, board(1, 2), "§d§lPress J", "§ffor the menu", "§7with the SRP", "§7client mod"),
        PRACTICE_INFO(Action.NONE, board(0, 2), "§5§lPractice", "§fKits, party tp", "§ftimed drills", "§7Hall: south"),
        HELP(Action.HELP, board(-1, 2), "§e§lHelp", "§f/srp help", "§7Guide: east", CLICK),
        SOLO(Action.SOLO, booth(WEST, -5), "§a§lSolo run", "§fJust you vs", "§fthe dragon", CLICK),
        COOP(Action.COOP, booth(WEST, 5), "§b§lCoop", "§fParty, invites", "§fand requests", CLICK),
        BATTLE(Action.BATTLE, booth(EAST, -5), "§c§lBattle", "§fRace one", "§fplayer, 1v1", CLICK),
        GUIDE(Action.GUIDE, booth(EAST, 5), "§d§lGuide book", "§fEvery command", "§fin one book", CLICK),
        PRACTICE(Action.PRACTICE, new Mount(0, 2, 12, BlockFace.NORTH), "§d§lPractice", "§fParty worlds,", "§fkits, drills", CLICK),
        PIEDAR(Action.PIEDAR, new Mount(1, 2, 12, BlockFace.NORTH), "§6§lPiedar", "§fPie chart", "§frange + quiz", CLICK),
        DRILLS_INFO(Action.NONE, new Mount(0, 3, 12, BlockFace.NORTH), "§d§lDrills", "§fon both sides", "§fSneak-click", "§ffor solo"),
        MAPLESS(PracticeFeature.MAPLESS, 13, "§6§lMapless", "§fFind buried", "§ftreasure"),
        RUINED_PORTAL(PracticeFeature.RUINED_PORTAL, 11, "§6§lRuined", "§6§lportal", "§fLight a portal"),
        VILLAGE(PracticeFeature.VILLAGE, 9, "§6§lVillage", "§fLoot, then", "§flight a portal"),
        SHIPWRECK(PracticeFeature.SHIPWRECK, 7, "§6§lShipwreck", "§fLoot, then", "§flight a portal"),
        TEMPLE(PracticeFeature.TEMPLE, 5, "§6§lDesert", "§6§ltemple", "§fLight a portal"),
        BASTION(PracticeFeature.BASTION, 3, "§6§lBastion", "§fGet 12", "§fender pearls"),
        FORTRESS(PracticeFeature.FORTRESS, -3, "§6§lFortress", "§fGet 6", "§fblaze rods"),
        STRONGHOLD(PracticeFeature.STRONGHOLD, -5, "§6§lStronghold", "§fStart close,", "§fenter the End"),
        INSIDE(PracticeFeature.INSIDE, -7, "§6§lPortal room", "§fStart inside,", "§fuse pie chart"),
        HUNT(PracticeFeature.HUNT, -9, "§6§lStronghold", "§6§lhunt", "§fThrow eyes"),
        BLIND(PracticeFeature.BLIND, -11, "§6§lBlind travel", "§fNether to", "§fstronghold"),
        END(PracticeFeature.END, -13, "§6§lThe End", "§fKill the", "§fdragon"),
        RECORDS(Action.RECORDS, recordBoard()),
        PARKOUR_INFO(Action.NONE, new Mount(16, 2, -2, BlockFace.SOUTH), "§b§lParkour", "§fStep on the", "§fgold plate", "§7Fall: last CP"),
        PARKOUR(Action.PARKOUR, List.of(new Mount(17, 2, -2, BlockFace.SOUTH), new Mount(18, 2, -2, BlockFace.SOUTH)));

        final Action action;
        final Optional<PracticeFeature> drill;
        final List<Mount> mounts;
        final List<String> lines;

        HubSign(Action action, Mount mount, String... lines) {
            this(action, Optional.empty(), List.of(mount), lines);
        }

        HubSign(Action action, List<Mount> mounts) {
            this(action, Optional.empty(), mounts);
        }

        HubSign(PracticeFeature drill, int x, String... lines) {
            this(Action.DRILL, Optional.of(drill), List.of(new Mount(x, 2, 13, BlockFace.NORTH)), append(lines, CLICK));
        }

        HubSign(Action action, Optional<PracticeFeature> drill, List<Mount> mounts, String... lines) {
            this.action = action;
            this.drill = drill;
            this.mounts = mounts;
            this.lines = List.of(lines);
        }

        /** The drill signs, in hall order, which is also the order of the records board. */
        static List<HubSign> drills() {
            return Arrays.stream(values()).filter(sign -> sign.drill.isPresent()).collect(Collectors.toList());
        }

        // Seen from the arrival, facing south, so east (x 1) is on the left
        private static Mount board(int x, int y) {
            return new Mount(x, y, -7, BlockFace.NORTH);
        }

        private static Mount booth(int side, int z) {
            return new Mount(facade(side, 2), 2, z, side == WEST ? BlockFace.EAST : BlockFace.WEST);
        }

        // One sign per drill in rows of five, last row centered; south is on the left
        private static List<Mount> recordBoard() {
            int count = PracticeFeature.values().length;
            return IntStream.range(0, count).mapToObj(i -> {
                int row = i / RECORD_ROW;
                int inRow = Math.min(RECORD_ROW, count - row * RECORD_ROW);
                return new Mount(facade(WEST, 2), 4 - row, (inRow - 1) / 2 - i % RECORD_ROW, BlockFace.EAST);
            }).collect(Collectors.toList());
        }

        private static String[] append(String[] lines, String last) {
            String[] all = Arrays.copyOf(lines, lines.length + 1);
            all[lines.length] = last;
            return all;
        }
    }

    private static final Map<PracticeFeature, String> DRILL_ICONS = Map.ofEntries(
            Map.entry(PracticeFeature.MAPLESS, "gold_block"),
            Map.entry(PracticeFeature.RUINED_PORTAL, "crying_obsidian"),
            Map.entry(PracticeFeature.VILLAGE, "hay_block"),
            Map.entry(PracticeFeature.SHIPWRECK, "stripped_spruce_wood"),
            Map.entry(PracticeFeature.TEMPLE, "chiseled_sandstone"),
            Map.entry(PracticeFeature.BASTION, "gilded_blackstone"),
            Map.entry(PracticeFeature.FORTRESS, "chiseled_nether_bricks"),
            Map.entry(PracticeFeature.STRONGHOLD, "chiseled_stone_bricks"),
            Map.entry(PracticeFeature.INSIDE, "mossy_stone_bricks"),
            Map.entry(PracticeFeature.HUNT, "end_portal_frame[eye=true,facing=north]"),
            Map.entry(PracticeFeature.BLIND, "crimson_nylium"),
            Map.entry(PracticeFeature.END, "end_stone_bricks"));

    // A method, not a constant, so HubSign never sees this class half initialized
    private static Map<HubSign, DyeColor> boothColors() {
        return Map.of(HubSign.SOLO, DyeColor.LIME, HubSign.COOP, DyeColor.CYAN, HubSign.BATTLE, DyeColor.RED, HubSign.GUIDE, DyeColor.MAGENTA);
    }

    /** Solid blocks, set first; a later write to a position wins. */
    final Map<Pos, String> blocks = new LinkedHashMap<>();
    /** Blocks that hang on others, such as signs, lanterns and plates, set after the solid ones. */
    final Map<Pos, String> attached = new LinkedHashMap<>();
    final Map<Pos, List<Pattern>> banners = new LinkedHashMap<>();
    final List<Label> labels = new ArrayList<>();
    /** Parkour plates in course order: the start, the checkpoints, then the finish. */
    final List<Pos> plates = new ArrayList<>();
    /** Where a fall puts you back, by the index of the last plate you reached. */
    final List<Spot> respawns = new ArrayList<>();
    final Spot arrival = new Spot(0.5, 1, -12.5, 0);
    /** Inside these x and z bounds, dropping below the plaza floor counts as a parkour fall. */
    final Pos parkourMin = new Pos(15, 0, -11);
    final Pos parkourMax = new Pos(33, 0, 11);

    private HubLayout() {
    }

    static HubLayout create() {
        HubLayout layout = new HubLayout();
        layout.grounds();
        layout.plaza();
        layout.fountain();
        layout.benches();
        layout.perimeter();
        layout.arrivalGate();
        layout.welcomeBoard();
        boothColors().forEach(layout::booth);
        layout.recordWall();
        layout.parkourGate();
        layout.parkourPool();
        layout.parkourCourse();
        layout.practiceHall();
        layout.trees();
        layout.signs();
        return layout;
    }

    static String signBlock(BlockFace facing) {
        return "dark_oak_wall_sign[facing=" + facing.name().toLowerCase() + "]";
    }

    /* ==========================================================
     *                      Writing blocks
     * ========================================================== */

    private void set(int x, int y, int z, String block) {
        Pos pos = new Pos(x, y, z);
        attached.remove(pos);
        banners.remove(pos);
        blocks.put(pos, block);
    }

    private void attach(int x, int y, int z, String block) {
        Pos pos = new Pos(x, y, z);
        blocks.remove(pos);
        attached.put(pos, block);
    }

    private void fill(int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        for (int x = x1; x <= x2; x++) {
            for (int y = y1; y <= y2; y++) {
                for (int z = z1; z <= z2; z++) set(x, y, z, block);
            }
        }
    }

    private void banner(int x, int y, int z, DyeColor color, BlockFace facing, Pattern... patterns) {
        attach(x, y, z, color.name().toLowerCase() + "_wall_banner[facing=" + facing.name().toLowerCase() + "]");
        banners.put(new Pos(x, y, z), List.of(patterns));
    }

    private void label(double x, double y, double z, String text) {
        labels.add(new Label(x, y, z, text));
    }

    private void lanternPost(int x, int z) {
        fill(x, 1, z, x, 2, z, POST);
        attach(x, 3, z, LANTERN);
    }

    private void signs() {
        for (HubSign sign : HubSign.values()) {
            sign.mounts.forEach(mount -> attach(mount.pos.x, mount.pos.y, mount.pos.z, signBlock(mount.facing)));
        }
    }

    /* ==========================================================
     *                      Ground and plaza
     * ========================================================== */

    static boolean inPlaza(int x, int z) {
        return Math.abs(x) <= 15 && Math.abs(z) <= 15 && Math.abs(x) + Math.abs(z) <= 26;
    }

    private static boolean onRim(int x, int z) {
        return inPlaza(x, z) && (Math.abs(x) == 15 || Math.abs(z) == 15 || Math.abs(x) + Math.abs(z) >= 25);
    }

    private static int hash(int x, int z) {
        return ((x * 73856093) ^ (z * 19349663) ^ 0x5bd1e995) & 0x7fffffff;
    }

    // Grass, wildflowers and the odd bush around the plaza
    private void grounds() {
        String[] flowers = {"poppy", "dandelion", "cornflower", "oxeye_daisy", "azure_bluet", "allium"};
        for (int x = MIN.x; x <= MAX.x; x++) {
            for (int z = MIN.z; z <= MAX.z; z++) {
                int roll = hash(x, z) % 100;
                if (inPlaza(x, z) || roll >= 20) continue;
                set(x, 1, z, roll < 14 ? "grass" : roll < 19 ? flowers[hash(z, x) % flowers.length] : HEDGE);
            }
        }
    }

    private void plaza() {
        for (int x = -15; x <= 15; x++) {
            for (int z = -15; z <= 15; z++) {
                if (inPlaza(x, z)) set(x, 0, z, plazaFloor(x, z));
            }
        }
    }

    private static String plazaFloor(int x, int z) {
        double ring = Math.hypot(x, z - 2);
        int roll = hash(x, z) % 100;
        if (onRim(x, z)) return BRICKS;
        if (ring > 4.6 && ring <= 6.2) return ring > 5.6 ? BLACKSTONE : QUARTZ;
        if (Math.abs(x) <= 1 || Math.abs(z) <= 1) return QUARTZ;
        if (Math.abs(x) == 2 || Math.abs(z) == 2) return BLACKSTONE;
        return roll < 7 ? "cracked_stone_bricks" : roll < 13 ? "mossy_stone_bricks" : "stone_bricks";
    }

    private void fountain() {
        int cz = 2;
        for (int x = -5; x <= 5; x++) {
            for (int z = cz - 5; z <= cz + 5; z++) fountainColumn(x, z, Math.hypot(x, z - cz));
        }
        fill(0, 1, cz, 0, 4, cz, PILLAR);
        set(0, 1, cz, "chiseled_quartz_block");
        set(0, 4, cz, "chiseled_quartz_block");
        set(0, 5, cz, "sea_lantern");
        set(0, 6, cz, "smooth_quartz_slab[type=bottom]");
        set(1, 1, cz, STAIRS + "[facing=west]");
        set(-1, 1, cz, STAIRS + "[facing=east]");
        set(0, 1, cz + 1, STAIRS + "[facing=north]");
        set(0, 1, cz - 1, STAIRS + "[facing=south]");
        for (int[] c : new int[][]{{1, 1}, {1, -1}, {-1, 1}, {-1, -1}}) set(c[0], 1, cz + c[1], SLAB);
        for (int[] p : new int[][]{{1, 3}, {-3, 1}, {-2, -2}, {3, -1}}) attach(p[0], 1, cz + p[1], "lily_pad");
        set(2, 0, cz - 2, "sea_pickle[pickles=3,waterlogged=true]");
        set(-2, 0, cz + 2, "sea_pickle[pickles=2,waterlogged=true]");
    }

    private void fountainColumn(int x, int z, double d) {
        if (d <= 1.5) {
            fill(x, -1, z, x, 0, z, BRICKS);
        } else if (d <= 3.6) {
            set(x, 0, z, "water");
            set(x, -1, z, (x + z) % 3 == 0 && d > 2.4 ? "sea_lantern" : "dark_prismarine");
        } else if (d <= 4.6) {
            set(x, 0, z, BRICKS);
            set(x, 1, z, "smooth_quartz_slab[type=bottom]");
        }
    }

    private void benches() {
        for (int side : new int[]{WEST, EAST}) {
            String facing = side == WEST ? "west" : "east";
            fill(8 * side, 1, 1, 8 * side, 1, 3, "dark_oak_stairs[facing=" + facing + "]");
            set(8 * side, 1, 0, "dark_oak_trapdoor[open=true,facing=north]");
            set(8 * side, 1, 4, "dark_oak_trapdoor[open=true,facing=south]");
        }
    }

    // Hedges on the rim, with a gap for the arrival gate, and lantern posts around the edges
    private void perimeter() {
        for (int x = -15; x <= 15; x++) {
            for (int z = -15; z <= 15; z++) {
                if (onRim(x, z) && !(z == -15 && Math.abs(x) <= 2)) set(x, 1, z, HEDGE);
            }
        }
        for (int[] p : new int[][]{{-6, -13}, {6, -13}, {-13, -8}, {13, -8}, {-13, 8}, {13, 8}, {-9, 10}, {9, 10}}) {
            lanternPost(p[0], p[1]);
        }
    }

    private void arrivalGate() {
        for (int side : new int[]{-3, 3}) {
            fill(side, 1, -15, side, 5, -15, PILLAR);
            set(side, 0, -15, BRICKS);
            banner(side, 4, -14, DyeColor.ORANGE, BlockFace.SOUTH, new Pattern(DyeColor.BLACK, PatternType.STRIPE_CENTER),
                    new Pattern(DyeColor.YELLOW, PatternType.TRIANGLE_BOTTOM), new Pattern(DyeColor.BLACK, PatternType.BORDER));
        }
        fill(-3, 6, -15, 3, 6, -15, BRICKS);
        set(-4, 6, -15, SLAB);
        set(4, 6, -15, SLAB);
        set(0, 6, -15, CHISELED);
        fill(-2, 7, -15, 2, 7, -15, SLAB);
        set(-2, 5, -15, STAIRS + "[facing=east,half=top]");
        set(2, 5, -15, STAIRS + "[facing=west,half=top]");
        attach(-1, 5, -15, HANGING);
        attach(1, 5, -15, HANGING);
    }

    private void welcomeBoard() {
        int z = -6;
        fill(-2, 0, z, 2, 3, z, BRICKS);
        fill(-2, 1, z, -2, 4, z, PILLAR);
        fill(2, 1, z, 2, 4, z, PILLAR);
        fill(-1, 4, z, 1, 4, z, CHISELED);
        fill(-1, 5, z, 1, 5, z, SLAB);
        set(-2, 5, z, "chiseled_quartz_block");
        set(2, 5, z, "chiseled_quartz_block");
        attach(-2, 6, z, LANTERN);
        attach(2, 6, z, LANTERN);
        set(0, 1, z - 1, STAIRS + "[facing=south]");
        set(-1, 1, z - 1, SLAB);
        set(1, 1, z - 1, SLAB);
        label(0.5, 6.4, z - 0.5, "§6§lWelcome!");
    }

    /* ==========================================================
     *                      Booths and the records board
     * ========================================================== */

    /** Block x on a facade: depth 0 faces the plaza, 3 is the back wall. */
    private static int facade(int side, int depth) {
        return side * (12 + depth);
    }

    private void booth(HubSign sign, DyeColor color) {
        Mount mount = sign.mounts.get(0);
        int side = Integer.signum(mount.pos.x);
        int cz = mount.pos.z;
        String glass = color.name().toLowerCase() + "_stained_glass";
        boothShell(side, cz, glass);
        boothRoof(side, cz);
        banner(facade(side, 2), 4, cz, color, mount.facing, new Pattern(DyeColor.WHITE, PatternType.RHOMBUS_MIDDLE),
                new Pattern(color, PatternType.CIRCLE_MIDDLE), new Pattern(DyeColor.BLACK, PatternType.BORDER));
        set(facade(side, 1), 1, cz - 1, "potted_azure_bluet");
        set(facade(side, 1), 1, cz + 1, "potted_allium");
        label(facade(side, -1) + 0.5, 6.4, cz + 0.5, sign.lines.get(0));
    }

    private void boothShell(int side, int cz, String glass) {
        for (int d = -1; d <= 3; d++) {
            for (int z = cz - 2; z <= cz + 2; z++) {
                set(facade(side, d), 0, z, d >= 0 && d <= 2 && z == cz ? CHISELED : BLACKSTONE);
                fill(facade(side, d), 1, z, facade(side, d), 4, z, "air");
            }
        }
        for (int z = cz - 2; z <= cz + 2; z++) {
            for (int y = 1; y <= 5; y++) set(facade(side, 3), y, z, Math.abs(z - cz) == 1 && (y == 2 || y == 3) ? glass : BRICKS);
        }
        for (int z : new int[]{cz - 2, cz + 2}) {
            fill(facade(side, 0), 1, z, facade(side, 0), 4, z, PILLAR);
            for (int y = 1; y <= 4; y++) {
                set(facade(side, 1), y, z, y == 2 || y == 3 ? glass : BRICKS);
                set(facade(side, 2), y, z, y == 2 || y == 3 ? glass : BRICKS);
            }
        }
    }

    private void boothRoof(int side, int cz) {
        String away = side == WEST ? "west" : "east";
        for (int z = cz - 2; z <= cz + 2; z++) {
            for (int d = 0; d <= 3; d++) set(facade(side, d), 5, z, BRICKS);
            set(facade(side, -1), 5, z, STAIRS + "[facing=" + away + "]");
            set(facade(side, 1), 6, z, SLAB);
            set(facade(side, 2), 6, z, SLAB);
            set(facade(side, 3), 6, z, z == cz ? CHISELED : BRICKS);
        }
        attach(facade(side, -1), 4, cz - 2, HANGING);
        attach(facade(side, -1), 4, cz + 2, HANGING);
    }

    private void recordWall() {
        for (int z = -2; z <= 2; z++) {
            for (int d = 0; d <= 2; d++) {
                set(facade(WEST, d), 0, z, d == 1 ? "gold_block" : BLACKSTONE);
                fill(facade(WEST, d), 1, z, facade(WEST, d), 5, z, "air");
            }
            fill(facade(WEST, 3), 1, z, facade(WEST, 3), 5, z, BRICKS);
            set(facade(WEST, 3), 6, z, SLAB);
            set(facade(WEST, 2), 5, z, STAIRS + "[facing=west,half=top]");
            set(facade(WEST, 2), 1, z, SLAB);
        }
        set(facade(WEST, 3), 6, 0, CHISELED);
        attach(facade(WEST, 2), 6, -2, LANTERN);
        attach(facade(WEST, 2), 6, 2, LANTERN);
        label(facade(WEST, 1) + 0.5, 6.6, 0.5, "§e§lPractice PBs");
    }

    /* ==========================================================
     *                      Parkour
     * ========================================================== */

    private void parkourGate() {
        for (int d = 0; d <= 3; d++) {
            int x = facade(EAST, d);
            for (int z = -2; z <= 2; z++) {
                set(x, 0, z, Math.abs(z) == 2 ? BRICKS : QUARTZ);
                fill(x, 1, z, x, 4, z, "air");
                set(x, 5, z, d == 0 || d == 3 ? BRICKS : "light_blue_stained_glass");
            }
            set(x, 4, -2, STAIRS + "[facing=south,half=top]");
            set(x, 4, 2, STAIRS + "[facing=north,half=top]");
            set(x, 6, 0, d == 0 || d == 3 ? CHISELED : SLAB);
        }
        label(facade(EAST, 0) + 0.5, 6.6, 0.5, "§b§lParkour");
    }

    // A pool under the course, walled in; falling into it sends you back to your last checkpoint
    private void parkourPool() {
        for (int x = 16; x <= 33; x++) {
            for (int z = -11; z <= 11; z++) {
                fill(x, -2, z, x, 4, z, "air");
                poolColumn(x, z);
            }
        }
        for (int z = -11; z <= 11; z++) {
            if (Math.abs(z) > 2) fill(15, -2, z, 15, -1, z, BRICKS);
        }
        for (int[] p : new int[][]{{33, -11}, {33, 11}, {16, -11}, {16, 11}, {33, 0}}) lanternPost(p[0], p[1]);
    }

    private void poolColumn(int x, int z) {
        if (x == 33 || Math.abs(z) == 11) {
            fill(x, -2, z, x, 0, z, BRICKS);
            set(x, 1, z, SLAB);
            return;
        }
        set(x, -2, z, x % 4 == 0 && z % 4 == 0 ? "sea_lantern" : "dark_prismarine");
        set(x, -1, z, "water");
    }

    private void parkourCourse() {
        landing();
        String[] cycle = {QUARTZ, BRICKS, "light_blue_stained_glass", PILLAR, BLACKSTONE, "cyan_terracotta"};
        int[][] jumps = {
                {20, 0, 0}, {22, 1, -1}, {24, 1, -3}, {25, 2, -5}, {27, 2, -6},
                {31, 3, -4}, {30, 3, -1}, {31, 4, 1}, {30, 4, 4},
                {27, 4, 7}, {25, 5, 8}, {23, 4, 7}, {21, 3, 6},
        };
        for (int i = 0; i < jumps.length; i++) column(jumps[i][0], jumps[i][1], jumps[i][2], cycle[i % cycle.length]);
        for (int x = 29; x <= 30; x++) for (int z = -7; z <= -6; z++) column(x, 2, z, QUARTZ);
        for (int x = 29; x <= 31; x++) for (int z = 6; z <= 7; z++) column(x, 4, z, QUARTZ);
        plate(18, 1, 0, "light_weighted_pressure_plate", new Spot(17.5, 1, 0.5, -90));
        plate(30, 3, -7, "heavy_weighted_pressure_plate", new Spot(29.5, 3, -5.5, 0));
        plate(31, 5, 7, "heavy_weighted_pressure_plate", new Spot(29.5, 5, 6.5, 90));
        plate(17, 2, 5, "light_weighted_pressure_plate", new Spot(17.5, 2, 5.5, 180));
        label(17.5, 3.4, 5.5, "§e§lFinish");
    }

    // The landing from the gate, its board, and the stairs up to the finish
    private void landing() {
        for (int x = 16; x <= 18; x++) {
            for (int z = -2; z <= 2; z++) column(x, 0, z, x == 18 ? BRICKS : QUARTZ);
            column(x, 0, 3, BRICKS);
            set(x, 1, 3, STAIRS + "[facing=south]");
            for (int z = 4; z <= 6; z++) column(x, 1, z, QUARTZ);
            column(x, 0, -3, BRICKS);
            fill(x, 1, -3, x, 3, -3, BRICKS);
            set(x, 4, -3, x == 17 ? CHISELED : SLAB);
        }
        set(18, 0, 0, "chiseled_quartz_block");
        set(17, 1, 5, "chiseled_quartz_block");
        attach(16, 5, -3, LANTERN);
        attach(18, 5, -3, LANTERN);
    }

    // A course block, held up by a thin post down to the pool floor
    private void column(int x, int y, int z, String top) {
        fill(x, -1, z, x, y - 1, z, POST);
        set(x, y, z, top);
    }

    private void plate(int x, int y, int z, String block, Spot respawn) {
        attach(x, y, z, block);
        plates.add(new Pos(x, y, z));
        respawns.add(respawn);
    }

    /* ==========================================================
     *                      Practice hall
     * ========================================================== */

    // Clears first, since the hall's ends cover rim hedges and grass
    private void practiceHall() {
        int half = HALL_HALF;
        fill(-half, 1, 11, half, 7, 13, "air");
        fill(-half, 0, 11, half, 0, 11, BRICKS);
        fill(-half, 0, 12, half, 0, 13, BLACKSTONE);
        fill(-half, 1, 14, half, 7, 14, BRICKS);
        for (int x = -half; x <= half; x++) set(x, 8, 14, Math.abs(x) % 4 == 1 ? CHISELED : SLAB);
        for (int x = -half; x <= half; x++) {
            if (Math.abs(x) > 2) hallBay(x);
        }
        fill(-half, 1, 11, -half, 5, 13, BRICKS);
        fill(half, 1, 11, half, 5, 13, BRICKS);
        HubSign.drills().forEach(sign -> {
            Pos pos = sign.mounts.get(0).pos;
            set(pos.x, 4, 14, DRILL_ICONS.get(sign.drill.orElseThrow()));
        });
        portal();
        label(7.5, 7.6, 12.5, "§6Drills");
        label(-7.5, 7.6, 12.5, "§6Drills");
    }

    // The portico roof, on pillars along the front edge so they never hide a drill sign
    private void hallBay(int x) {
        if (Math.abs(x) % 4 == 0 && Math.abs(x) < HALL_HALF) {
            fill(x, 1, 11, x, 4, 11, PILLAR);
            set(x, 5, 11, "chiseled_quartz_block");
        }
        if (Math.abs(x) % 4 == 2) attach(x, 5, 12, "soul_lantern[hanging=true]");
        set(x, 6, 11, STAIRS + "[facing=south]");
        fill(x, 6, 12, x, 6, 13, BRICKS);
    }

    // A dormant portal in the middle of the hall, the way into practice
    private void portal() {
        fill(-2, 1, 13, -2, 6, 13, "crying_obsidian");
        fill(2, 1, 13, 2, 6, 13, "crying_obsidian");
        fill(-1, 1, 13, 1, 1, 13, "obsidian");
        fill(-1, 2, 13, 1, 6, 13, "purple_stained_glass");
        fill(-1, 7, 13, 1, 7, 13, "crying_obsidian");
        set(-2, 7, 13, CHISELED);
        set(2, 7, 13, CHISELED);
        fill(-3, 8, 13, 3, 8, 13, BRICKS);
        fill(-2, 9, 13, 2, 9, 13, BRICKS);
        set(-3, 8, 13, SLAB);
        set(3, 8, 13, SLAB);
        set(-2, 9, 13, SLAB);
        set(2, 9, 13, SLAB);
        set(0, 9, 13, CHISELED);
        set(0, 10, 13, SLAB);
        fill(-2, 0, 12, 2, 0, 12, "obsidian");
        set(0, 0, 12, "crying_obsidian");
        label(0.5, 8.0, 12.5, "§d§lPractice");
    }

    /* ==========================================================
     *                      Trees
     * ========================================================== */

    private void trees() {
        planter(-11, -11, "oak");
        planter(11, -11, "birch");
        int[][] spots = {{-19, -9, 5}, {-19, 9, 5}, {-18, 0, 6}, {-9, -19, 5}, {9, -19, 6}, {0, 19, 6}, {-10, 18, 5}, {10, 18, 5}};
        for (int i = 0; i < spots.length; i++) tree(spots[i][0], spots[i][1], i % 2 == 0 ? "birch" : "oak", spots[i][2]);
    }

    private void planter(int x, int z, String wood) {
        fill(x - 2, 0, z - 2, x + 2, 0, z + 2, BRICKS);
        fill(x - 1, 0, z - 1, x + 1, 0, z + 1, "grass_block");
        // Grass under the trunk decays to dirt, so every rebuild would redo it
        set(x, 0, z, "dirt");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) set(x + dx, 1, z + dz, (dx + dz) % 2 == 0 ? "fern" : "azure_bluet");
        }
        tree(x, z, wood, 5);
    }

    private void tree(int x, int z, String wood, int height) {
        for (int y = height - 2; y <= height + 1; y++) {
            int r = y >= height ? 1 : 2;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    boolean corner = Math.abs(dx) == r && Math.abs(dz) == r;
                    boolean trim = r == 1 ? y == height + 1 : hash(x + dx + y, z + dz) % 2 == 0;
                    if (!(corner && trim)) set(x + dx, y, z + dz, wood + "_leaves[persistent=true]");
                }
            }
        }
        fill(x, 1, z, x, height, z, wood + "_log");
        if ("oak".equals(wood)) set(x + 1, height - 1, z, "shroomlight");
    }
}
