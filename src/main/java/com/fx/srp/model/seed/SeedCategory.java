package com.fx.srp.model.seed;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Represents a category of seeds used for controlled or filtered world generation.
 *
 * <p>A {@code SeedCategory} groups together:</p>
 * <ul>
 *     <li>A {@link SeedType}, describing the world feature present near spawn</li>
 *     <li>A weight value, used for weighted random selection</li>
 *     <li>A list of long integer seed values belonging to that category</li>
 * </ul>
 */
@AllArgsConstructor
public class SeedCategory {

    @Getter private final SeedType seedType;
    @Getter private final int weight;
    @Getter private final List<Long> seeds;

    /**
     * Represents a type of seed, with a given structure near spawn
     */
    @Getter
    public enum SeedType {
        MAPLESS("zsg"),
        MAPLESS_OP("zsgop"),
        VILLAGE("zsgvillage"),
        VILLAGE_OP("zsgvillageop"),
        TEMPLE("zsgtemple"),
        TEMPLE_OP("zsgtempleop"),
        SHIPWRECK("zsgshipwreck"),
        SHIPWRECK_OP("zsgshipwreckop"),
        RUINED_PORTAL("rpseedbank"),
        UNFILTERED(null),
        RANDOM(null);

        private static final String OP_SUFFIX = "_OP";

        private final String fsgName;

        SeedType(String fsgName) {
            this.fsgName = fsgName;
        }

        /**
         * Whether seeds of this type come from the filtered seeds API.
         *
         * @return {@code false} for {@code UNFILTERED} and {@code RANDOM}
         */
        public boolean isFiltered() {
            return fsgName != null;
        }

        /**
         * Whether this is the stricter OP version of a filtered type.
         *
         * @return {@code true} for types such as {@code VILLAGE_OP}
         */
        public boolean isOp() {
            return name().endsWith(OP_SUFFIX);
        }

        /**
         * The OP version of this type, if the filtered seeds API has one.
         *
         * @return the OP type, or empty for types without one
         */
        public Optional<SeedType> op() {
            if (isOp()) return Optional.of(this);
            return Arrays.stream(values()).filter(type -> type.name().equals(name() + OP_SUFFIX)).findFirst();
        }

        /** A filtered type picked with equal chance among the OP or the plain ones. */
        public static SeedType anyFiltered(boolean op) {
            SeedType[] types = Arrays.stream(values()).filter(type -> type.isFiltered() && type.isOp() == op)
                    .toArray(SeedType[]::new);
            return types[ThreadLocalRandom.current().nextInt(types.length)];
        }

        /**
         * The plain version of an OP type.
         *
         * @return {@code VILLAGE} for {@code VILLAGE_OP}; any other type returns itself
         */
        public SeedType base() {
            return isOp() ? valueOf(name().substring(0, name().length() - OP_SUFFIX.length())) : this;
        }
    }
}
