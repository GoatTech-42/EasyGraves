package dev.goattech.easygraves;

final class Experience {
    private Experience() { }

    // Matches the vanilla player death reward, not the whole experience bar.
    static int deathReward(int level) { return Math.clamp(7L * level, 0, 100); }

    static int points(int level, float progress, int nextLevelCost) {
        long l = Math.clamp(level, 0, 21_864);
        long p = l >= 32 ? (9 * l * l - 325 * l + 4440) / 2
                : l >= 17 ? (5 * l * l - 81 * l + 720) / 2 : l * l + 6 * l;
        return (int) Math.clamp(p + Math.round(progress * nextLevelCost), 0, Integer.MAX_VALUE);
    }
}
