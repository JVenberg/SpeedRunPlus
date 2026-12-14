package com.fx.srp.managers.practice;

import org.bukkit.block.BlockFace;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

/** What is buried round the player and where, relative to the way they face. */
final class PiedarLayout {

    private static final List<BlockFace> CLOCKWISE = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH,
            BlockFace.WEST);
    private static final int CHEST_WEIGHT = 4;
    private static final int SPAWNER_WEIGHT = 4;
    private static final int PORTAL_WEIGHT = 2;
    // Most rounds keep to the front and behind line, the pie chart's classic mix-up
    private static final double FRONT_BEHIND_CHANCE = 0.7;

    /** A side of the player, clockwise from the way they face. */
    enum Side {
        FRONT("in front"),
        RIGHT("to the right"),
        BEHIND("behind"),
        LEFT("to the left");

        private final String words;

        Side(String words) {
            this.words = words;
        }

        String words() {
            return words;
        }

        BlockFace from(BlockFace facing) {
            return CLOCKWISE.get((CLOCKWISE.indexOf(facing) + ordinal()) % CLOCKWISE.size());
        }

        Side turned(int quarters) {
            return values()[(ordinal() + quarters) % values().length];
        }
    }

    /** One buried kind on one side. */
    static final class Spot {
        final Side side;
        final PiedarHide hide;

        Spot(Side side, PiedarHide hide) {
            this.side = side;
            this.hide = hide;
        }
    }

    final List<Spot> spots;

    private PiedarLayout(List<Spot> spots) {
        this.spots = spots.stream().sorted(Comparator.comparing(spot -> spot.side)).collect(Collectors.toList());
    }

    static BlockFace randomFacing(Random random) {
        return CLOCKWISE.get(random.nextInt(CLOCKWISE.size()));
    }

    static PiedarLayout random(Random random) {
        List<Side> sides = new ArrayList<>(List.of(Side.values()));
        if (random.nextDouble() < FRONT_BEHIND_CHANCE) sides = new ArrayList<>(List.of(Side.FRONT, Side.BEHIND));
        Collections.shuffle(sides, random);
        int count = 1 + random.nextInt(2);
        List<Spot> spots = new ArrayList<>();
        for (int i = 0; i < count; i++) spots.add(new Spot(sides.get(i), randomHide(random)));
        return new PiedarLayout(spots);
    }

    /** Nouns and sides only, as the quiz choices read. */
    String describe() {
        return spots.stream().map(spot -> spot.hide.noun() + " " + spot.side.words()).collect(Collectors.joining(", "));
    }

    /** Three wrong answers close to this one: flipped, swapped kind, one more or one fewer. */
    List<String> distractors(int count, Random random) {
        Set<String> near = new LinkedHashSet<>();
        near.add(turned(2).describe());
        near.add(turned(1).describe());
        for (int i = 0; i < spots.size(); i++) {
            for (PiedarHide other : PiedarHide.values()) {
                if (other != spots.get(i).hide) near.add(replaced(i, new Spot(spots.get(i).side, other)).describe());
            }
        }
        if (spots.size() > 1) {
            near.add(new PiedarLayout(spots.subList(0, 1)).describe());
            near.add(new PiedarLayout(spots.subList(1, 2)).describe());
        } else {
            List<Spot> more = new ArrayList<>(spots);
            more.add(new Spot(spots.get(0).side.turned(2), randomHide(random)));
            near.add(new PiedarLayout(more).describe());
        }
        near.remove(describe());
        List<String> picked = new ArrayList<>(near);
        Collections.shuffle(picked, random);
        picked = new ArrayList<>(picked.subList(0, Math.min(count, picked.size())));
        while (picked.size() < count) {
            String other = random(random).describe();
            if (!other.equals(describe()) && !picked.contains(other)) picked.add(other);
        }
        return picked;
    }

    private PiedarLayout turned(int quarters) {
        return new PiedarLayout(spots.stream().map(spot -> new Spot(spot.side.turned(quarters), spot.hide))
                .collect(Collectors.toList()));
    }

    private PiedarLayout replaced(int index, Spot spot) {
        List<Spot> changed = new ArrayList<>(spots);
        changed.set(index, spot);
        return new PiedarLayout(changed);
    }

    private static PiedarHide randomHide(Random random) {
        int roll = random.nextInt(CHEST_WEIGHT + SPAWNER_WEIGHT + PORTAL_WEIGHT);
        if (roll < CHEST_WEIGHT) return PiedarHide.CHEST;
        return roll < CHEST_WEIGHT + SPAWNER_WEIGHT ? PiedarHide.SPAWNER : PiedarHide.PORTAL;
    }
}
