package dev.affonso.foundryapparatus.compat.ftbchunks;

import dev.ftb.mods.ftbchunks.api.ClaimResult;
import dev.ftb.mods.ftbchunks.api.FTBChunksAPI;
import dev.ftb.mods.ftblibrary.icon.Color4I;
import dev.ftb.mods.ftblibrary.math.ChunkDimPos;
import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import dev.ftb.mods.ftbteams.api.Team;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Every FTB type stays here, so loading the test class never needs the mods. */
final class FtbChunksProbe {

    private FtbChunksProbe() {
    }

    /** Claims the chunk of {@code pos} for a new server team (no player is a member); returns the claim's outcome. */
    static String claim(ServerLevel level, BlockPos pos, String name) throws Exception {
        Team team = FTBTeamsAPI.api().getManager().createServerTeam(level.getServer().createCommandSourceStack(), name, name, Color4I.WHITE);
        ClaimResult result = FTBChunksAPI.api().getManager().getOrCreateData(team)
                .claim(level.getServer().createCommandSourceStack(), new ChunkDimPos(level, pos), false);
        return result.isSuccess() ? "claimed" : String.valueOf(result.getMessage().getString());
    }

    static boolean claimed(ServerLevel level, BlockPos pos) {
        return FTBChunksAPI.api().getManager().getChunk(new ChunkDimPos(level, pos)) != null;
    }

    static void unclaim(ServerLevel level, BlockPos pos) {
        var chunk = FTBChunksAPI.api().getManager().getChunk(new ChunkDimPos(level, pos));
        if (chunk != null) {
            chunk.getTeamData().unclaim(level.getServer().createCommandSourceStack(), new ChunkDimPos(level, pos), false);
        }
    }
}
