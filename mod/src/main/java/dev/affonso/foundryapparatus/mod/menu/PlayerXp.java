package dev.affonso.foundryapparatus.mod.menu;

import net.minecraft.world.entity.player.Player;

/**
 * A player's experience as whole points, with the vanilla level curve: the points a level needs, the points it takes to
 * reach a level from 0, and setting a total back as level and progress. Totals are capped at {@link Integer#MAX_VALUE}.
 */
public final class PlayerXp {

    private PlayerXp() {
    }

    /** Points needed to go from {@code level} to the next one (vanilla {@code getXpNeededForNextLevel}). */
    public static long neededForNext(long level) {
        if (level >= 30) {
            return 112 + (level - 30) * 9;
        }
        return level >= 15 ? 37 + (level - 15) * 5 : 7 + level * 2;
    }

    /** Points it takes to reach {@code level} from level 0. */
    public static long pointsForLevel(long level) {
        if (level <= 16) {
            return level * level + 6 * level;
        }
        if (level <= 31) {
            return (long) Math.floor(2.5 * level * level - 40.5 * level + 360);
        }
        return (long) Math.floor(4.5 * level * level - 162.5 * level + 2220);
    }

    /** The points within the current level (its progress bar). */
    public static long progressPoints(Player player) {
        return Math.round(player.experienceProgress * neededForNext(player.experienceLevel));
    }

    /** The player's total points: the levels reached plus the progress in the current one. */
    public static long total(Player player) {
        return pointsForLevel(player.experienceLevel) + progressPoints(player);
    }

    /** Sets the player's experience to {@code points} in total, as level and progress. */
    public static void setTotal(Player player, long points) {
        long total = Math.max(0, Math.min(Integer.MAX_VALUE, points));
        long level = 0;
        while (pointsForLevel(level + 1) <= total) {
            level++;
        }
        player.experienceLevel = (int) level;
        player.experienceProgress = (float) (total - pointsForLevel(level)) / neededForNext(level);
        player.totalExperience = (int) total;
    }

    /**
     * The points that putting {@code levels} into a machine takes: the progress of the current level counts as the first
     * one, so a player at level 5 and a half gives the half first, then whole levels.
     */
    public static long depositPoints(Player player, int levels) {
        long progress = progressPoints(player);
        long target = Math.max(0, player.experienceLevel - (progress > 0 ? levels - 1 : levels));
        return Math.max(0, total(player) - pointsForLevel(target));
    }

    /** The points that taking out {@code levels} gives: enough to reach {@code levels} more than the current level. */
    public static long withdrawPoints(Player player, int levels) {
        return Math.max(0, pointsForLevel((long) player.experienceLevel + levels) - total(player));
    }
}
