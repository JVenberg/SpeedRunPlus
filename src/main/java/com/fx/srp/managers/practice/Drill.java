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

    private final PracticeFeature feature;
    private final Optional<BastionType> layout;

    Drill(PracticeFeature feature) {
        this.feature = feature;
        this.layout = Optional.empty();
    }

    Drill(PracticeFeature feature, BastionType layout) {
        this.feature = feature;
        this.layout = Optional.of(layout);
    }

    /** Where the personal best is kept in {@code practice-pbs.yml}. */
    public String key() {
        return feature.key() + layout.map(type -> "-" + type.id()).orElse("");
    }

    public String label() {
        if (feature == PracticeFeature.END) return "Dragon";
        String name = feature.getDisplayName();
        String layoutName = layout.map(type -> " (" + type.id() + ")").orElse("");
        return Character.toUpperCase(name.charAt(0)) + name.substring(1) + layoutName;
    }

    /** Every drill in the hall's order, with a bastion for each layout. */
    public static List<Drill> all() {
        List<Drill> drills = new ArrayList<>();
        for (PracticeFeature feature : PracticeFeature.values()) {
            if (feature != PracticeFeature.BASTION) drills.add(new Drill(feature));
            else Arrays.stream(BastionType.values()).forEach(type -> drills.add(new Drill(feature, type)));
        }
        return drills;
    }

    /** The drill a personal best was kept for, including a bastion of unknown layout. */
    static Optional<Drill> byKey(String key) {
        return Stream.concat(all().stream(), Stream.of(new Drill(PracticeFeature.BASTION)))
                .filter(drill -> drill.key().equals(key)).findFirst();
    }
}
