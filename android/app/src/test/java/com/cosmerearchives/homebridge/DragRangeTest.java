package com.cosmerearchives.homebridge;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class DragRangeTest {
    @Test public void selectsSkippedPositionsAndRestoresWhenReversing() {
        Set<Integer> values = new HashSet<>(Set.of(1, 6));
        var drag = new DragRange<>(values, i -> i, 4);
        assertEquals(Set.of(1,4,6), values);
        drag.extend(8);
        assertEquals(Set.of(1,4,5,6,7,8), values);
        drag.extend(2);
        assertEquals(Set.of(1,2,3,4,6), values);
        drag.extend(4);
        assertEquals(Set.of(1,4,6), values);
    }

    @Test public void startsOnMarkedItemToDeselect() {
        Set<Integer> values = new HashSet<>(Set.of(0,2,3,5));
        var drag = new DragRange<>(values, i -> i, 3);
        drag.extend(0);
        assertEquals(Set.of(5), values);
        drag.extend(5);
        assertEquals(Set.of(0,2), values);
    }

    @Test public void edgeSpeedIsBoundedAndReverses() {
        assertEquals(-1f, DragRange.edgeSpeed(-20,500,80),0f);
        assertEquals(-.25f, DragRange.edgeSpeed(40,500,80),0f);
        assertEquals(0f, DragRange.edgeSpeed(200,500,80),0f);
        assertEquals(.25f, DragRange.edgeSpeed(460,500,80),0f);
        assertEquals(1f, DragRange.edgeSpeed(600,500,80),0f);
    }
}
