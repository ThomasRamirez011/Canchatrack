package co.edu.unipamplona.canchatrack.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import co.edu.unipamplona.canchatrack.documents.api.ConsentKind;
import co.edu.unipamplona.canchatrack.documents.application.ConsentService;
import co.edu.unipamplona.canchatrack.documents.application.ConsentStore;

class ConsentServiceTest {

    private final List<String> stored = new ArrayList<>();
    private final ConsentStore store = new ConsentStore() {
        @Override
        public void insertAuthenticatedAcceptance(UUID guardianId, UUID playerId, ConsentKind kind, String versionText) {
            stored.add(kind + ":" + versionText);
        }

        @Override
        public void insertUploadedEvidence(UUID guardianId, UUID playerId, ConsentKind kind, String versionText,
                                           UUID evidenceFileId, UUID recordedBy) {
            stored.add("EVIDENCE:" + kind + ":" + versionText + ":" + evidenceFileId + ":" + recordedBy);
        }
    };
    private final ConsentService service = new ConsentService(store);

    @Test
    void recordsTheAcceptedTextVersion() {
        service.recordAuthenticatedAcceptance(UUID.randomUUID(), UUID.randomUUID(), ConsentKind.DATA_PROCESSING, "v1");

        assertThat(stored).containsExactly("DATA_PROCESSING:v1");
    }

    @Test
    void rejectsMissingOrOversizedVersionText() {
        UUID g = UUID.randomUUID();
        UUID p = UUID.randomUUID();
        assertThatThrownBy(() -> service.recordAuthenticatedAcceptance(g, p, ConsentKind.PARTICIPATION, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordAuthenticatedAcceptance(g, p, ConsentKind.PARTICIPATION, "x".repeat(51)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordAuthenticatedAcceptance(g, p, null, "v1"))
                .isInstanceOf(NullPointerException.class);
        assertThat(stored).isEmpty();
    }

    @Test
    void recordsAnUploadedEvidenceConsentWithItsFileAndAuthor() {
        UUID file = UUID.randomUUID();
        UUID author = UUID.randomUUID();

        service.recordUploadedEvidence(UUID.randomUUID(), UUID.randomUUID(), ConsentKind.PARTICIPATION, "v1", file, author);

        assertThat(stored).containsExactly("EVIDENCE:PARTICIPATION:v1:" + file + ":" + author);
    }

    @Test
    void anEvidenceConsentRequiresFileAuthorKindAndAValidVersionText() {
        UUID g = UUID.randomUUID();
        UUID p = UUID.randomUUID();
        UUID file = UUID.randomUUID();
        UUID author = UUID.randomUUID();
        assertThatThrownBy(() -> service.recordUploadedEvidence(g, p, ConsentKind.PARTICIPATION, " ", file, author))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordUploadedEvidence(g, p, ConsentKind.PARTICIPATION, "x".repeat(51), file, author))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordUploadedEvidence(g, p, ConsentKind.PARTICIPATION, "v1", null, author))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> service.recordUploadedEvidence(g, p, ConsentKind.PARTICIPATION, "v1", file, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> service.recordUploadedEvidence(g, p, null, "v1", file, author))
                .isInstanceOf(NullPointerException.class);
        assertThat(stored).isEmpty();
    }
}
