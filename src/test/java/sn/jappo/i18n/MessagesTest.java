package sn.jappo.i18n;

import org.junit.jupiter.api.Test;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Moment;
import sn.jappo.shared.i18n.Text;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Textes du serveur : chaque langue a toutes les clés du français, avec les mêmes paramètres ;
 * toute clé citée dans le code existe ; aucun message d'erreur n'est écrit en dur.
 */
class MessagesTest {

    private static final Path I18N = Path.of("src/main/resources/i18n");
    private static final Path JAVA = Path.of("src/main/java");
    private static final Pattern PARAM = Pattern.compile("\\{(\\w+)}");
    private static final Pattern KEY = Pattern.compile("\"([a-z][a-zA-Z0-9]*(?:\\.[a-zA-Z0-9_]+)+)\"");

    @Test
    void chaque_langue_a_toutes_les_cles_avec_les_memes_parametres() throws IOException {
        Properties fr = load("messages.properties");
        for (String language : Languages.SUPPORTED) {
            if (language.equals(Languages.DEFAULT)) continue;
            Properties other = load("messages_" + language + ".properties");
            assertThat(other.stringPropertyNames()).as("clés de %s", language).isEqualTo(fr.stringPropertyNames());
            for (String key : fr.stringPropertyNames()) {
                assertThat(params(other.getProperty(key))).as("paramètres de %s (%s)", key, language)
                        .isEqualTo(params(fr.getProperty(key)));
            }
        }
    }

    @Test
    void toute_cle_citee_dans_le_code_existe() throws IOException {
        Set<String> keys = load("messages.properties").stringPropertyNames();
        Set<String> roots = keys.stream().map(k -> k.substring(0, k.indexOf('.'))).collect(Collectors.toSet());
        List<String> unknown = new ArrayList<>();
        for (Path file : javaFiles()) {
            Matcher m = KEY.matcher(Files.readString(file));
            while (m.find()) {
                String key = m.group(1);
                if (!roots.contains(key.substring(0, key.indexOf('.')))) continue;
                if (key.endsWith(".")) continue; // clé composée à l'exécution
                if (keys.contains(key) || keys.contains(key + ".other") || keys.stream().anyMatch(k -> k.startsWith(key + "."))) continue;
                unknown.add(JAVA.relativize(file) + " : " + key);
            }
        }
        assertThat(unknown).as("clés inconnues").isEmpty();
    }

    @Test
    void aucun_message_d_erreur_ecrit_en_dur() throws IOException {
        Pattern[] calls = {
                Pattern.compile("(?:forbidden|unauthenticated)\\(\\s*\"([^\"]*)\""),
                Pattern.compile("conflict\\(\\s*\"[A-Z_]+\"\\s*,\\s*\"([^\"]*)\""),
                Pattern.compile("invalid\\(\\s*\"[^\"]*\"\\s*,\\s*\"[A-Z_]+\"\\s*,\\s*\"([^\"]*)\""),
                Pattern.compile("new ApiException\\([^,]+,\\s*\"[A-Z_]+\"\\s*,\\s*\"([^\"]*)\""),
        };
        List<String> written = new ArrayList<>();
        for (Path file : javaFiles()) {
            String source = Files.readString(file);
            for (Pattern call : calls) {
                Matcher m = call.matcher(source);
                while (m.find()) {
                    if (!m.group(1).matches("[a-z][a-zA-Z0-9]*(\\.[a-zA-Z0-9_]+)+")) written.add(JAVA.relativize(file) + " : " + m.group(1));
                }
            }
        }
        assertThat(written).as("messages en dur").isEmpty();
    }

    @Test
    void parametres_pluriels_et_dates_suivent_la_langue() {
        assertThat(Messages.in("en", "error.notFound")).isEqualTo("This item can’t be found.");
        assertThat(Messages.in("de", "error.notFound")).isEqualTo(Messages.in("fr", "error.notFound"));
        assertThat(Messages.in("fr", "date.dayTime", "day", "lundi", "time", "10:00")).isEqualTo("lundi à 10:00");

        Instant at = Instant.parse("2026-11-30T10:00:00Z");
        Moment moment = Moment.of(at, ZoneId.of("Africa/Dakar"), "dayTime");
        assertThat(moment.in("fr")).isEqualTo("lundi 30 novembre à 10:00");
        assertThat(moment.in("en")).isEqualTo("Monday 30 November at 10:00");
        assertThat(Moment.of(LocalDate.of(2026, 5, 12), "short").in("fr")).isEqualTo("12/05");

        // Rangé en JSON puis relu : même rendu
        Text text = Text.of("date.dayTime", "day", Text.of("error.notFound"), "time", moment);
        Text again = Text.fromMap(roundTrip(text.toMap()));
        assertThat(again.in("en")).isEqualTo(text.in("en"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> roundTrip(Map<String, Object> map) {
        tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();
        return json.readValue(json.writeValueAsString(map), Map.class);
    }

    private static Properties load(String name) throws IOException {
        Properties p = new Properties();
        try (Reader reader = Files.newBufferedReader(I18N.resolve(name), StandardCharsets.UTF_8)) {
            p.load(reader);
        }
        return p;
    }

    private static Set<String> params(String text) {
        Set<String> out = new TreeSet<>();
        Matcher m = PARAM.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> files = Files.walk(JAVA)) {
            return files.filter(f -> f.toString().endsWith(".java")).toList();
        }
    }
}
