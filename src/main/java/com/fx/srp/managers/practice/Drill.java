package com.fx.srp.managers.practice;

import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** A timed practice attempt as its personal best is kept: bastions keep one per layout. */
@EqualsAndHashCode
public final class Drill {

    private final String key;
    @EqualsAndHashCode.Exclude
    private final String label;

    private Drill(String key, String label) {
        this.key = key;
        this.label = label;
    }

    static Drill of(PracticeFeature feature) {
        String label = feature == PracticeFeature.END ? "Dragon" : capitalized(feature.getDisplayName());
        return new Drill(feature.key(), label);
    }

    static Drill of(PracticeFeature feature, BastionType layout) {
        String label = capitalized(feature.getDisplayName()) + " (" + layout.id() + ")";
        return new Drill(feature.key() + "-" + layout.id(), label);
    }

    static Drill of(PiedarScenario scenario) {
        return new Drill("piedar-" + scenario.getId(), "Piedar (" + scenario.getId() + ")");
    }

    /** Where the personal best is kept in {@code practice-pbs.yml}. */
    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    /** Hall drills in order, a bastion per layout, then piedar scenarios. */
    public static List<Drill> all() {
        List<Drill> drills = new ArrayList<>();
        for (PracticeFeature feature : PracticeFeature.values()) {
            if (feature != PracticeFeature.BASTION) drills.add(of(feature));
            else Arrays.stream(BastionType.values()).forEach(type -> drills.add(of(feature, type)));
        }
        Arrays.stream(PiedarScenario.values()).forEach(scenario -> drills.add(of(scenario)));
        return drills;
    }

    /** The drill a personal best was kept for, including a bastion of unknown layout. */
    static Optional<Drill> byKey(String key) {
        return Stream.concat(all().stream(), Stream.of(of(PracticeFeature.BASTION)))
                .filter(drill -> drill.key.equals(key)).findFirst();
    }

    private static String capitalized(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
