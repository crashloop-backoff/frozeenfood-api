package com.lezzat.b2b2c.frozenfood.entity;

/**
 * Bucket waktu untuk kalibrasi ETA berdasarkan jam berangkat (0-23, zona Asia/Jakarta).
 * PAGI: 5-9, SIANG: 10-15, SORE: 16-19, MALAM: 20-4 (melewati tengah malam).
 */
public enum EtaBucket {
    PAGI(5, 9),
    SIANG(10, 15),
    SORE(16, 19),
    MALAM(20, 4);

    private final int dariJam;
    private final int sampaiJam;

    EtaBucket(int dariJam, int sampaiJam) {
        this.dariJam = dariJam;
        this.sampaiJam = sampaiJam;
    }

    public int getDariJam() {
        return dariJam;
    }

    public int getSampaiJam() {
        return sampaiJam;
    }

    public boolean cocok(int jamLokal) {
        int jam = Math.floorMod(jamLokal, 24);
        if (dariJam <= sampaiJam) {
            return jam >= dariJam && jam <= sampaiJam;
        }
        return jam >= dariJam || jam <= sampaiJam;
    }

    public static EtaBucket dariJam(int jamLokal) {
        int jam = Math.floorMod(jamLokal, 24);
        for (EtaBucket bucket : values()) {
            if (bucket.cocok(jam)) {
                return bucket;
            }
        }
        return MALAM;
    }
}
