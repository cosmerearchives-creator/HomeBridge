package com.cosmerearchives.homebridge;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntFunction;

// Only the part of the range that changes needs updating. Retracing a drag
// restores the selection that existed before the long press.
final class DragRange<T> {
    private final Set<T> selection;
    private final Set<T> original;
    private final IntFunction<T> item;
    private final int anchor;
    private final boolean adding;
    private int end;

    DragRange(Set<T> selection, IntFunction<T> item, int anchor) {
        this.selection = selection;
        this.original = new HashSet<>(selection);
        this.item = item;
        this.anchor = this.end = anchor;
        adding = !selection.contains(item.apply(anchor));
        update(anchor, adding);
    }

    private void update(int position, boolean mark) {
        if (mark) selection.add(item.apply(position));
        else selection.remove(item.apply(position));
    }

    boolean extend(int position) {
        if (end == position) return false;
        for (int i = Math.min(end, position); i <= Math.max(end, position); i++) {
            boolean included = i >= Math.min(anchor, position) && i <= Math.max(anchor, position);
            update(i, included ? adding : original.contains(item.apply(i)));
        }
        end = position;
        return true;
    }

    static float edgeSpeed(float y, int height, float band) {
        float zone = Math.min(band, height / 3f);
        if (zone <= 0) return 0;
        float distance = Math.min(y, height - y);
        if (distance >= zone) return 0;
        float fraction = 1 - Math.max(0, distance) / zone;
        return (y < height / 2f ? -1 : 1) * fraction * fraction;
    }
}
