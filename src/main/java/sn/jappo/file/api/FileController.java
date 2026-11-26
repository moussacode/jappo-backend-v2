package sn.jappo.file.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.util.UUID;

/** Téléversement (docs/api.md, § 8.7). Le téléchargement passe par l'objet qui contient le fichier. */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class FileController {

    public record FileResponse(UUID id, String name, String contentType, long size) {
        public static FileResponse of(StoredFile f) {
            return new FileResponse(f.getId(), f.getOriginalName(), f.getContentType(), f.getSizeBytes());
        }
    }

    private final FileService files;

    public FileController(FileService files) {
        this.files = files;
    }

    @Operation(summary = "Téléverser un fichier", description = "Multipart, champ « file ». 25 Mo au plus ; type lu sur le contenu.")
    @Authorize(Action.FILE_UPLOAD)
    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public FileResponse upload(@PathVariable UUID orgId, @RequestParam("file") MultipartFile file) {
        return FileResponse.of(files.upload(CurrentMember.require(), file));
    }
}
