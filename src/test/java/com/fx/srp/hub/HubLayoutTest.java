package com.fx.srp.hub;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class HubLayoutTest {

    @Test
    void everyLilyPadFloatsOnWater() {
        HubLayout layout = HubLayout.create();
        List<HubLayout.Pos> pads = layout.attached.entrySet().stream()
                .filter(entry -> entry.getValue().equals("lily_pad")).map(Map.Entry::getKey)
                .collect(Collectors.toList());
        assertFalse(pads.isEmpty());
        for (HubLayout.Pos pad : pads) {
            String below = layout.blocks.get(new HubLayout.Pos(pad.x, pad.y - 1, pad.z));
            assertEquals("water", below, "lily pad at " + pad.x + " " + pad.y + " " + pad.z);
        }
    }
}
