package co.edu.unipamplona.canchatrack.documents.api;

import java.util.UUID;

/** Fachada pública: existencia de archivos almacenados, para validar referencias desde otros módulos (p. ej. el acta). */
public interface StoredFileDirectory {

    boolean exists(UUID fileId);

    /** @return si el archivo existe y lo subió esa cuenta (un archivo ajeno o inexistente responde igual: {@code false}) */
    boolean isUploadedBy(UUID fileId, UUID userId);
}
