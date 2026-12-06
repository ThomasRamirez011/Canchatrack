package co.edu.unipamplona.canchatrack.players.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Puerto de salida: panel de evaluadores vigente de un jugador. Las escrituras exigen una transacción activa. */
public interface EvaluatorPanelStore {

    /** Bloquea el expediente hasta el fin de la transacción. */
    Optional<PlayerRecord> lockPlayer(UUID playerId);

    /** Evaluadores vigentes, ordenados por identificador. */
    List<UUID> currentPanel(UUID playerId);

    /** Cierra (valid_to) las asignaciones vigentes del panel; el historial se conserva. */
    void closeCurrentPanel(UUID playerId);

    /** Alta de un integrante sin acta: lo asigna la coordinación. */
    void insertMember(UUID playerId, UUID evaluatorId, UUID createdBy);
}
