package Diplo10.service;

import Diplo10.exception.NotFoundException;
import Diplo10.entity.Game;
import Diplo10.entity.Player;
import Diplo10.entity.Team;
import Diplo10.repository.GameRepository;
import Diplo10.repository.PlayerRepository;
import Diplo10.repository.TeamRepository;
import Diplo10.service.orchestration.NetworkService;
import Diplo10.service.orchestration.OrchestrationService;
import Diplo10.service.vpn.VpnService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import jakarta.transaction.Transactional;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class GameService {

    private final GameRepository gameRepository;
    private final TeamRepository teamRepository;
    private final PlayerRepository playerRepository;
    private final OrchestrationService orchestrationService;
    private final NetworkService networkService;
    private final VpnService vpnService;

    /**
     * Starts a game, all or nothing: a game is only fair if every team has a
     * container its players can reach, so any failure, including in the VPN
     * steps, tears down what was already created and leaves the game in its
     * lobby state rather than running and unplayable. The database changes
     * roll back with the transaction, but containers and networks do not, so
     * they are removed here explicitly.
     */
    @Transactional
    public Game startGame(Game game) {
        // Without WireGuard nobody could reach the containers; refuse before
        // creating anything (503)
        vpnService.requireAvailable();

        // Create one shared network for the entire game
        String networkId = networkService.createIsolatedNetwork(game);

        try {
            for (Team team : game.getTeam_list()) {
                orchestrationService.setupTeamContainer(game, team, networkId);
                // Ensure all team members have a VPN config assigned
                for (Player p : team.getTeam_members()) {
                    vpnService.ensureVpnConfig(p);
                }
            }
            // Attach WireGuard to the network
            vpnService.includeNetwork(networkId);
            // Add per-player firewall rules
            vpnService.authorizeGameAccess(game, networkId);
        } catch (Exception e) {
            System.err.println("Failed to start game " + game.getName() + ": " + e.getMessage());
            undoStart(game, networkId);
            throw new IllegalStateException(
                    "Could not start the game: " + e.getMessage() + ". No teams were started.");
        }

        game.setStarted_at(LocalDateTime.now());
        return gameRepository.save(game);
    }

    /**
     * Removes what a failed start created, in the same order as a teardown:
     * grants first (best effort, some may not exist yet), then WireGuard off
     * the network, then containers and network.
     */
    private void undoStart(Game game, String networkId) {
        try {
            vpnService.revokeGameAccess(game, networkId);
        } catch (Exception e) {
            System.err.println("Could not revoke VPN access while undoing the start of "
                    + game.getName() + ": " + e.getMessage());
        }
        vpnService.excludeNetwork(networkId);
        orchestrationService.terminateGame(game);
    }

    public void endGame(Game game, Team winner) {
        game.setFinished_at(LocalDateTime.now());
        game.setWinnerTeam(winner);
        gameRepository.save(game);

        tearDown(game);
    }

    public boolean dismissGame(Long gameId, String username) {
        Game game = gameRepository.findById(gameId)
                .orElseThrow(() -> new NotFoundException("Game not found"));

        // Find the player
        Player player = playerRepository.findByPlayer(username)
                .orElseThrow(() -> new NotFoundException("Player not found"));

        // Remove player from their team in this game
        for (Team team : game.getTeam_list()) {
            if (team.getTeam_members().removeIf(m -> m.getPlayer().equals(username))) {
                teamRepository.save(team);
                break;
            }
        }

        // Hand the game over if the creator is the one leaving: start and stop
        // are creator-only, so a creator-less game could never be run again
        if (game.getCreated_by() != null && game.getCreated_by().getPlayer().equals(username)) {
            game.setCreated_by(remainingPlayer(game, username));
            gameRepository.save(game);
        }

        // Check if any players remain across all teams
        boolean anyPlayersLeft = game.getTeam_list().stream()
                .anyMatch(t -> !t.getTeam_members().isEmpty());

        if (!anyPlayersLeft) {
            // Nobody is left to play it. Tear down the running containers and
            // network first, or they would keep running with nothing
            // referencing them.
            if (game.getStarted_at() != null && game.getFinished_at() == null) {
                tearDown(game);
            }
            gameRepository.delete(game);
            return true; // game deleted
        }

        return false; // game still exists
    }

    /**
     * Revokes the players' access, detaches WireGuard and only then removes the
     * containers and the network: Docker refuses to delete a network that
     * WireGuard is still attached to, so the other order leaked every game's
     * network and subnet.
     */
    private void tearDown(Game game) {
        String networkId = networkService.getIsolatedNetworkId(game);
        if (networkId != null) {
            // Best effort: an unreachable VPN manager must not leave the
            // containers running. It can only be unreachable after it or its
            // container stopped, and it flushes all rules when it starts again.
            try {
                vpnService.revokeGameAccess(game, networkId);
            } catch (Exception e) {
                System.err.println("Could not revoke VPN access for game " + game.getName() + ": " + e.getMessage());
            }
            vpnService.excludeNetwork(networkId);
        }

        orchestrationService.terminateGame(game);
    }

    /**
     * Any player still in the game other than the one leaving, or null when
     * nobody remains.
     */
    private Player remainingPlayer(Game game, String leaving) {
        return game.getTeam_list().stream()
                .flatMap(team -> team.getTeam_members().stream())
                .filter(member -> !member.getPlayer().equals(leaving))
                .findFirst()
                .orElse(null);
    }
}
