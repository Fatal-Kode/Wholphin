package com.github.damontecres.wholphin.util;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Recognizes MPEG-2 picture coding extensions in a sampled span of an MKV remux. */
public final class Mpeg2MixedCadence {
    private static final int SOFT_LIMIT = 20;
    private static final int INTERLACED_LIMIT = 30;

    private Mpeg2MixedCadence() {}

    public static int scan(byte[] data) {
        Evidence evidence = new Evidence();
        List<Picture> group = new ArrayList<>();
        int temporalReference = -1;
        for (int i = 0; i + 8 < data.length; i++) {
            if (data[i] != 0 || data[i + 1] != 0 || data[i + 2] != 1) continue;
            switch (data[i + 3] & 255) {
                case 0x00:
                    temporalReference = ((data[i + 4] & 255) << 2) | ((data[i + 5] & 255) >>> 6);
                    break;
                case 0xb3:
                case 0xb8:
                    evidence.consume(group);
                    group.clear();
                    temporalReference = -1;
                    break;
                case 0xb5:
                    if (temporalReference >= 0 && (data[i + 4] & 240) == 128) {
                        if ((data[i + 6] & 3) == 3) {
                            group.add(new Picture(temporalReference, (data[i + 8] & 128) != 0,
                                    (data[i + 7] & 2) != 0));
                        } else {
                            // Field-coded pictures are interlaced evidence as well.
                            group.add(new Picture(temporalReference, false, false));
                        }
                        temporalReference = -1;
                    }
                    break;
                default:
                    break;
            }
            i += 3;
        }
        evidence.consume(group);
        return (evidence.hasSoft ? 1 : 0) | (evidence.hasInterlaced ? 2 : 0);
    }

    private static final class Picture {
        final int order;
        final boolean progressive;
        final boolean repeat;

        Picture(int order, boolean progressive, boolean repeat) {
            this.order = order;
            this.progressive = progressive;
            this.repeat = repeat;
        }
    }

    private static final class Evidence {
        boolean hasSoft;
        boolean hasInterlaced;
        int soft;
        int interlaced;
        boolean lastRepeat;

        void consume(List<Picture> group) {
            group.sort(Comparator.comparingInt(picture -> picture.order));
            for (Picture picture : group) {
                if (picture.progressive) {
                    soft = soft > 0 && lastRepeat != picture.repeat ? soft + 1 : 1;
                    interlaced = 0;
                    lastRepeat = picture.repeat;
                    hasSoft |= soft >= SOFT_LIMIT;
                } else {
                    soft = 0;
                    interlaced = picture.repeat ? 0 : interlaced + 1;
                    hasInterlaced |= interlaced >= INTERLACED_LIMIT;
                }
            }
        }
    }
}
