package Diplo10.service.orchestration;

import Diplo10.entity.ContainerEntity;
import Diplo10.entity.Game;
import Diplo10.entity.Player;
import Diplo10.entity.SlaEvent;
import Diplo10.entity.Team;
import Diplo10.repository.ContainerRepository;
import Diplo10.repository.GameRepository;
import Diplo10.repository.PlayerRepository;
import Diplo10.repository.SlaEventRepository;
import Diplo10.repository.TeamRepository;
import Diplo10.service.GameService;
import com.github.dockerjava.api.DockerClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Covers the periodic checks in MonitoringService.monitorContainers.
 */
@ExtendWith(MockitoExtension.class)
class MonitoringServiceTest {

    @Mock private DockerClient dockerClient;
    @Mock private GameRepository gameRepository;
    @Mock private ContainerRepository containerRepository;
    @Mock private TeamRepository teamRepository;
    @Mock private PlayerRepository playerRepository;
    @Mock private SlaEventRepository slaEventRepository;
    @Mock private GameService gameService;

    @InjectMocks private MonitoringService monitoringService;

    private Game game;
    private Team alpha;
    private Team bravo;

    @BeforeEach
    void setUp() {
        alpha = team("alpha", player("alice"));
        bravo = team("bravo", player("bob"));

        game = new Game();
        game.setId(1L);
        game.setName("test-game");
        game.setStarted_at(LocalDateTime.now());
        game.setTeam_list(new ArrayList<>(List.of(alpha, bravo)));
    }

    @Test
    @DisplayName("a disqualification that ends the game stops the checks, so the winner is not disqualified too")
    void winnerIsNotCheckedAfterTheGameEnds() {
        when(gameRepository.findAll()).thenReturn(List.of(game));
        when(containerRepository.findByGameAndDisqualifiedFalse(game))
                .thenReturn(List.of(container(alpha), container(bravo)));
        // alpha's container no longer answers, so its flag check fails
        when(dockerClient.execCreateCmd("container-alpha"))
                .thenThrow(new RuntimeException("container is not running"));
        // like the real endGame, which also removes the remaining containers
        doAnswer(invocation -> {
            game.setFinished_at(LocalDateTime.now());
            return null;
        }).when(gameService).endGame(game, bravo);

        monitoringService.monitorContainers();

        verify(gameService).endGame(game, bravo);
        verify(dockerClient, never()).execCreateCmd("container-bravo");
        assertThat(alpha.isDisqualified()).isTrue();
        assertThat(bravo.isDefeated()).isFalse();
        assertThat(bravo.isDisqualified()).isFalse();
        assertThat(bravo.getScore()).isZero();
    }

    @Test
    @DisplayName("disqualifying the only team of a one-team game ends it without a winner")
    void oneTeamGameEndsWhenItsTeamIsDisqualified() {
        game.setTeam_list(new ArrayList<>(List.of(alpha)));
        when(gameRepository.findAll()).thenReturn(List.of(game));
        when(containerRepository.findByGameAndDisqualifiedFalse(game))
                .thenReturn(List.of(container(alpha)));
        // alpha's container no longer answers, so its flag check fails
        when(dockerClient.execCreateCmd("container-alpha"))
                .thenThrow(new RuntimeException("container is not running"));

        monitoringService.monitorContainers();

        assertThat(alpha.isDisqualified()).isTrue();
        verify(gameService).endGame(game, null);
    }

    // ── service availability (service_check label) ────────────────────

    @Test
    @DisplayName("containers without a service_check are checked for HTTP on port 80, as before the label")
    void missingServiceCheckMeansHttpOnPort80() throws Exception {
        FakeContainer fake = monitorOne(null);

        assertThat(fake.commands).anyMatch(c -> c.contains("http://localhost:80/"));
        assertThat(alpha.isDisqualified()).isFalse();
    }

    @Test
    @DisplayName("tcp:21 checks the port with a connection instead of HTTP")
    void tcpServiceIsCheckedByConnecting() throws Exception {
        FakeContainer fake = monitorOne("tcp:21");

        assertThat(fake.commands).anyMatch(c -> c.contains("/dev/tcp/127.0.0.1/21"));
        assertThat(fake.commands).noneMatch(c -> c.contains("curl"));
        assertThat(alpha.isDisqualified()).isFalse();
    }

    @Test
    @DisplayName("every listed service must answer: a closed FTP port disqualifies even with a working web server")
    void oneClosedServiceDisqualifies() throws Exception {
        FakeContainer fake = new FakeContainer();
        fake.closedPorts.add("21");
        monitorOne("http:80,tcp:21", fake);

        assertThat(alpha.isDisqualified()).isTrue();
        verify(gameService).endGame(game, bravo);
        ArgumentCaptor<SlaEvent> events = ArgumentCaptor.forClass(SlaEvent.class);
        verify(slaEventRepository, atLeastOnce()).save(events.capture());
        assertThat(events.getAllValues())
                .anyMatch(e -> e.getCheckType().equals("SERVICE_AVAILABILITY")
                        && !e.isPassed() && e.getDetails().startsWith("tcp:21"));
    }

    @Test
    @DisplayName("an HTTP error status on a declared port disqualifies")
    void httpErrorDisqualifies() throws Exception {
        FakeContainer fake = new FakeContainer();
        fake.httpStatus = "500";
        monitorOne("http:8080", fake);

        assertThat(fake.commands).anyMatch(c -> c.contains("http://localhost:8080/"));
        assertThat(alpha.isDisqualified()).isTrue();
    }

    @Test
    @DisplayName("none skips the port check and leaves it to healthcheck.sh")
    void noneSkipsThePortCheck() throws Exception {
        FakeContainer fake = monitorOne("none");

        assertThat(fake.commands).noneMatch(c -> c.contains("curl") || c.contains("/dev/tcp/"));
        assertThat(fake.commands).anyMatch(c -> c.contains("/healthcheck.sh"));
        assertThat(alpha.isDisqualified()).isFalse();
    }

    @Test
    @DisplayName("a stored value that is not valid is checked as http:80, never run as given")
    void malformedStoredValueFallsBack() {
        assertThat(MonitoringService.serviceEntries("tcp:21; rm -rf /")).containsExactly("http:80");
        assertThat(MonitoringService.serviceEntries(null)).containsExactly("http:80");
        assertThat(MonitoringService.serviceEntries("none")).isEmpty();
        assertThat(MonitoringService.serviceEntries("http:80,tcp:21")).containsExactly("http:80", "tcp:21");
    }

    /** Runs one monitoring pass over alpha's container, which answers everything. */
    private FakeContainer monitorOne(String serviceCheck) throws Exception {
        FakeContainer fake = new FakeContainer();
        monitorOne(serviceCheck, fake);
        return fake;
    }

    private void monitorOne(String serviceCheck, FakeContainer fake) throws Exception {
        ContainerEntity container = container(alpha);
        container.setServiceCheck(serviceCheck);
        container.setFlagPath("/home/flag.txt");
        when(gameRepository.findAll()).thenReturn(List.of(game));
        when(containerRepository.findByGameAndDisqualifiedFalse(game)).thenReturn(List.of(container));

        MonitoringService service = spy(monitoringService);
        doAnswer(invocation -> fake.exec((String[]) invocation.getRawArguments()[1], container.getFlag()))
                .when(service).execInContainer(eq("container-alpha"), any(String[].class));

        service.monitorContainers();
    }

    /** Answers the monitoring's commands like a healthy container, apart from what a test changes. */
    private static class FakeContainer {
        final List<String> commands = new ArrayList<>();
        final Set<String> closedPorts = new HashSet<>();
        String httpStatus = "200";

        String exec(String[] cmd, String flag) {
            String command = String.join(" ", cmd);
            commands.add(command);
            if (command.contains("cat ")) {
                return flag;
            }
            if (command.contains("curl")) {
                return httpStatus;
            }
            if (command.contains("/dev/tcp/")) {
                String port = command.substring(command.lastIndexOf('/') + 1);
                if (closedPorts.contains(port)) {
                    throw new RuntimeException("Exit code 1");
                }
            }
            return "";
        }
    }

    // ── fixtures ────────────────────────────────────────────────────────

    private static Player player(String name) {
        Player player = new Player(name, "secret");
        player.setPoints(0);
        return player;
    }

    private static Team team(String name, Player member) {
        Team team = new Team(name);
        team.addPlayer(member);
        return team;
    }

    private static ContainerEntity container(Team team) {
        return ContainerEntity.builder()
                .containerId("container-" + team.getName())
                .team(team)
                .flag("HAS{" + team.getName() + "}")
                .build();
    }
}
