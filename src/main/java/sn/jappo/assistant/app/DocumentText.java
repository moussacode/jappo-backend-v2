package sn.jappo.assistant.app;

import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.xml.sax.SAXException;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;

import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Le texte d'un fichier, pour que l'assistant puisse le lire : PDF, Word, PowerPoint (et Excel).
 * Un fichier stocké ne change jamais : le texte extrait est gardé en mémoire (les plus récents).
 */
@Component
public class DocumentText {

    /** Au-delà, le texte est coupé : assez pour un livrable ou une fiche, sans noyer le modèle. */
    public static final int MAX_CHARS = 15_000;
    private static final long MAX_BYTES = 15L * 1024 * 1024;
    private static final Set<String> READABLE = Set.of(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "text/plain", "text/markdown", "text/csv");
    private static final Logger LOG = LoggerFactory.getLogger(DocumentText.class);

    private final FileService files;
    private final Map<UUID, String> cache = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, String> eldest) {
            return size() > 200;
        }
    });

    public DocumentText(FileService files) {
        this.files = files;
    }

    public static boolean readable(StoredFile file) {
        return file != null && READABLE.contains(file.getContentType()) && file.getSizeBytes() <= MAX_BYTES;
    }

    /** Le texte d'un document (format détecté sur le contenu), coupé à {@link #MAX_CHARS}. */
    static String extract(InputStream in) throws Exception {
        BodyContentHandler handler = new BodyContentHandler(MAX_CHARS);
        try {
            new AutoDetectParser().parse(in, handler, new Metadata(), new ParseContext());
        } catch (SAXException e) {
            // Limite atteinte : on garde le début du document
            if (!e.getClass().getSimpleName().contains("WriteLimit")) throw e;
        }
        String text = handler.toString().replaceAll("[ \\t\\x0B\\f]+", " ").replaceAll("\n{3,}", "\n\n").strip();
        return text.length() >= MAX_CHARS - 10 ? text + " […]" : text;
    }

    /** Le texte du fichier, ou null s'il n'est pas lisible (image, format inconnu, fichier abîmé). */
    public String of(StoredFile file) {
        if (!readable(file)) return null;
        String cached = cache.get(file.getId());
        if (cached != null) return cached.isEmpty() ? null : cached;
        String text = "";
        try (InputStream in = files.open(file).content()) {
            text = extract(in);
        } catch (Exception e) {
            LOG.warn("Assistant : texte illisible pour le fichier {} ({}) : {}", file.getId(), file.getContentType(), e.getMessage());
        }
        cache.put(file.getId(), text);
        return text.isEmpty() ? null : text;
    }
}
