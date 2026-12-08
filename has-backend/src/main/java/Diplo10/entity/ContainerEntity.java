package Diplo10.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ContainerEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    private String containerId;

    @OneToOne
    @JoinColumn(name = "team_name")
    private Team team;

    @ManyToOne
    @JoinColumn(name = "game_id")
    private Game game;

    private String networkId;
    private String image;
    private LocalDateTime createdAt;
    private String ipAddress;

    @JsonIgnore
    private String flag;

    private Integer points;

    @JsonIgnore
    private String rootPassword;

    private String flagPath;

    /**
     * Services the monitoring checks for availability, e.g. {@code http:80,tcp:21}
     * or {@code none}; see {@code ContainerService.safeServiceCheck}. Null for
     * containers created before the field existed, which means {@code http:80}.
     */
    private String serviceCheck;

    private boolean disqualified;
}
