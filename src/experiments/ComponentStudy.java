package experiments;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Experiment client for the final-term study (teacher's guideline no. 2): replace one component of
 * SUM-Safe at a time and measure its contribution, and compare SUM-Safe with a recent incremental
 * HUIM algorithm (IM-HUI, ETASR 2025) and with EIHI (the incremental baseline of the SUM paper).
 *
 * <p><b>Part "components".</b> Every variant differs from the default SUM-Safe (DFS, ascending-TWU
 * item order, TWU filter on, remaining-utility pruning on, sorted-array lists) in exactly one
 * component, except {@code map-id}, the midterm HashMap/BitSet implementation, which is compared with
 * {@code order-id} (same order, different data structure):</p>
 * <table>
 *   <caption>Variants</caption>
 *   <tr><th>variant</th><th>component replaced</th></tr>
 *   <tr><td>default</td><td>none</td></tr>
 *   <tr><td>bfs</td><td>search strategy: DFS → BFS (level-wise)</td></tr>
 *   <tr><td>order-id</td><td>item order: TWU ascending → item identifier</td></tr>
 *   <tr><td>order-utility</td><td>item order: TWU ascending → utility ascending (SPMF SUM)</td></tr>
 *   <tr><td>no-twu</td><td>pruning: TWU filter removed</td></tr>
 *   <tr><td>no-ru</td><td>pruning: remaining-utility bound removed</td></tr>
 *   <tr><td>no-pruning</td><td>pruning: both removed</td></tr>
 *   <tr><td>map-id</td><td>data structure: arrays → HashMap + BitSet (with ID order)</td></tr>
 * </table>
 * <p>All variants run without a recency window (maxR unbounded) so they solve the plain HUI task;
 * their HUI sets must be identical, which {@code components_agreement.txt} checks.</p>
 *
 * <p><b>Part "incremental".</b> The database is inserted in equal batches; after every batch the
 * algorithm reports all HUIs of the cumulative database. SUM-Safe keeps its history in memory,
 * IM-HUI keeps the transactions in memory and re-mines, EIHI updates its utility lists and trie.</p>
 *
 * <p>Each run is a separate JVM (via {@link RunBaseline}); every point has a deadline. Thresholds are
 * run from the highest (easiest) to the lowest; after a missed deadline the lower thresholds of that
 * variant are recorded as SKIPPED. Repeats after a failure are skipped too.</p>
 *
 * <p>Usage: {@code ComponentStudy outputDir [parts=components,incremental]
 * [datasets=chess,mushroom,foodmart,connect] [repeats=3] [timeout=60] [xmx=4g] [updates=5]}.</p>
 */
public final class ComponentStudy {
    /**
     * A dataset and the thresholds used for it.
     *
     * @param name        short name
     * @param file        file in datasets/
     * @param thresholds  minimum utilities of the component part (any order)
     * @param incremental minimum utility of the incremental part
     */
    record Dataset(String name, String file, long[] thresholds, long incremental) {
    }

    /** Datasets of the study; thresholds chosen from the midterm runs so that HUIs exist at the lowest. */
    static final List<Dataset> DATASETS = List.of(
            new Dataset("chess", "chess_utility_spmf.txt", new long[]{500_000, 600_000, 700_000}, 600_000),
            new Dataset("mushroom", "mushroom_utility_spmf.txt", new long[]{350_000, 400_000, 500_000}, 400_000),
            new Dataset("foodmart", "foodmart.txt", new long[]{1_202, 2_403, 6_006}, 2_403),
            new Dataset("connect", "connect_utility_spmf.txt", new long[]{16_000_000, 17_000_000, 18_000_000}, 18_000_000));

    /** Component variants: name → RunBaseline algorithm followed by its options. */
    static final Map<String, List<String>> VARIANTS = new LinkedHashMap<>();

    static {
        VARIANTS.put("default", List.of("sum-safe"));
        VARIANTS.put("bfs", List.of("sum-safe", "search=bfs"));
        VARIANTS.put("order-id", List.of("sum-safe", "order=id"));
        VARIANTS.put("order-utility", List.of("sum-safe", "order=utility"));
        VARIANTS.put("no-twu", List.of("sum-safe", "twu=false"));
        VARIANTS.put("no-ru", List.of("sum-safe", "pruning=false"));
        VARIANTS.put("no-pruning", List.of("sum-safe", "twu=false", "pruning=false"));
        VARIANTS.put("map-id", List.of("sum-safe-map"));
    }

    /** Algorithms of the incremental comparison. */
    static final List<String> INCREMENTAL = List.of("sum-safe", "im-hui", "eihi");

    /** Option names accepted by this client. */
    private static final Set<String> OPTIONS = Set.of("parts", "datasets", "repeats", "timeout", "xmx", "updates");

    /** Utility class; not instantiated. */
    private ComponentStudy() {
    }

    /**
     * Run the selected parts and write their CSV files.
     *
     * @param args output folder followed by key=value options
     * @throws Exception if an option is invalid or a file cannot be written
     */
    public static void main(String[] args) throws Exception {
        // Step 1: options.
        if (args.length < 1) throw new IllegalArgumentException("components outputDir [key=value ...]");
        Path out = Path.of(args[0]).toAbsolutePath().normalize();
        Map<String, String> o = new LinkedHashMap<>();
        for (String token : Arrays.copyOfRange(args, 1, args.length)) {
            int split = token.indexOf('=');
            if (split <= 0 || !OPTIONS.contains(token.substring(0, split)))
                throw new IllegalArgumentException("Unknown option " + token + "; accepted: " + OPTIONS);
            o.put(token.substring(0, split), token.substring(split + 1));
        }
        Set<String> parts = new LinkedHashSet<>(List.of(o.getOrDefault("parts", "components,incremental").split(",")));
        Set<String> names = new LinkedHashSet<>(List.of(o.getOrDefault("datasets", "chess,mushroom,foodmart,connect").split(",")));
        List<Dataset> datasets = new ArrayList<>();
        for (Dataset d : DATASETS) if (names.remove(d.name())) datasets.add(d);
        if (!names.isEmpty()) throw new IllegalArgumentException("Unknown dataset(s) " + names);
        int repeats = Integer.parseInt(o.getOrDefault("repeats", "3"));
        int updates = Integer.parseInt(o.getOrDefault("updates", "5"));
        PaperExperiments.Settings s = new PaperExperiments.Settings(Integer.parseInt(o.getOrDefault("timeout", "60")),
                o.getOrDefault("xmx", "4g"), Integer.MAX_VALUE, updates, "0.1", 100, 2);
        if (repeats < 1 || updates < 1 || s.timeout() < 1) throw new IllegalArgumentException("repeats, updates, timeout must be positive");
        Files.createDirectories(out.resolve("logs"));
        writeEnvironment(out, datasets, repeats, s, parts);

        // Step 2: run the parts.
        if (parts.contains("components")) components(out, datasets, repeats, s);
        if (parts.contains("incremental")) incremental(out, datasets, repeats, s);
        System.out.println("Done. Draw the figures with: python scripts/plot_component_study.py " + out);
    }

    /**
     * Component part: every variant × dataset × threshold × repeat, one JVM each.
     *
     * @param out      output folder
     * @param datasets datasets to run
     * @param repeats  repeats per point
     * @param s        deadline and heap settings
     * @throws Exception if a run cannot be started or a file cannot be written
     */
    private static void components(Path out, List<Dataset> datasets, int repeats, PaperExperiments.Settings s) throws Exception {
        Path csv = out.resolve("components.csv");
        Files.writeString(csv, "dataset,min_utility,variant,repeat,status,time_ms,peak_mb,hui,digest,joins,nodes,pruned,active"
                + System.lineSeparator(), StandardCharsets.UTF_8);
        for (Dataset d : datasets) {
            Path input = Path.of("datasets", d.file()).toAbsolutePath();
            long[] descending = d.thresholds().clone();
            Arrays.sort(descending);
            for (Map.Entry<String, List<String>> variant : VARIANTS.entrySet()) {
                boolean failed = false;
                for (int i = descending.length - 1; i >= 0; i--) {
                    long minUtil = descending[i];
                    for (int r = 1; r <= repeats; r++) {
                        // A variant that missed the deadline is not run again on harder points.
                        if (failed) {
                            append(csv, d.name(), minUtil, variant.getKey(), r, "SKIPPED", "", "", "", "", "", "", "", "");
                            continue;
                        }
                        List<String> extra = new ArrayList<>(variant.getValue().subList(1, variant.getValue().size()));
                        extra.add("maxR=" + Integer.MAX_VALUE);
                        PaperExperiments.Run run = PaperExperiments.child(out, d.name() + "-" + minUtil + "-" + variant.getKey() + "-r" + r,
                                variant.getValue().get(0), input, minUtil, s, extra, 1);
                        Map<String, String> m = run.result();
                        append(csv, d.name(), minUtil, variant.getKey(), r, run.status(), m.get("total_ms"), m.get("peak_heap_mb"),
                                m.get("hui"), m.get("digest"), m.get("joins"), m.get("nodes"), m.get("pruned"), m.get("active"));
                        failed = !run.status().equals("OK");
                    }
                }
            }
        }
        agreement(csv, out.resolve("components_agreement.txt"), 0, 2, 8);
    }

    /**
     * Incremental part: SUM-Safe, IM-HUI and EIHI on equal batches, per-update time and memory.
     *
     * @param out      output folder
     * @param datasets datasets to run
     * @param repeats  repeats per algorithm
     * @param s        deadline, heap and number of updates
     * @throws Exception if a run cannot be started or a file cannot be written
     */
    private static void incremental(Path out, List<Dataset> datasets, int repeats, PaperExperiments.Settings s) throws Exception {
        Path csv = out.resolve("incremental.csv");
        Files.writeString(csv, "dataset,min_utility,algorithm,repeat,update,transactions,status,time_ms,peak_mb,hui,final_digest"
                + System.lineSeparator(), StandardCharsets.UTF_8);
        for (Dataset d : datasets) {
            Path input = Path.of("datasets", d.file()).toAbsolutePath();
            for (String algorithm : INCREMENTAL) {
                for (int r = 1; r <= repeats; r++) {
                    List<String> extra = new ArrayList<>(List.of("batches=" + s.updates()));
                    if (algorithm.equals("sum-safe")) extra.add("maxR=" + Integer.MAX_VALUE);
                    PaperExperiments.Run run = PaperExperiments.child(out, d.name() + "-inc-" + algorithm + "-r" + r,
                            algorithm, input, d.incremental(), s, extra, s.updates());
                    // One row per update; the digest of the last snapshot goes on every row of the run.
                    String digest = run.result().getOrDefault("digest", "");
                    for (Map<String, String> u : run.updates())
                        append(csv, d.name(), d.incremental(), algorithm, r, u.get("index"), u.get("transactions"),
                                u.get("status"), u.get("ms"), u.get("peak_mb"), u.get("hui"), digest);
                    if (run.updates().isEmpty())
                        append(csv, d.name(), d.incremental(), algorithm, r, "", "", run.status(), "", "", "", "");
                    if (!run.status().equals("OK")) break; // no repeats after a failure
                }
            }
        }
        agreement(csv, out.resolve("incremental_agreement.txt"), 0, 2, 10);
    }

    /**
     * Check that all successful runs of the same dataset (and threshold) returned the same HUI set.
     *
     * @param csv         CSV to read
     * @param report      report to write
     * @param keyColumn   first key column (dataset)
     * @param nameColumn  column holding the variant or algorithm name
     * @param digestColumn column holding the HUI digest
     * @throws IOException if a file cannot be read or written
     */
    private static void agreement(Path csv, Path report, int keyColumn, int nameColumn, int digestColumn) throws IOException {
        List<String> rows = Files.readAllLines(csv, StandardCharsets.UTF_8);
        Map<String, Map<String, Set<String>>> groups = new TreeMap<>();
        for (String row : rows.subList(1, rows.size())) {
            String[] f = row.split(",", -1);
            if (f.length <= digestColumn || f[digestColumn].isEmpty()) continue;
            String key = f[keyColumn] + " minUtil=" + f[1];
            groups.computeIfAbsent(key, k -> new TreeMap<>()).computeIfAbsent(f[nameColumn], k -> new LinkedHashSet<>()).add(f[digestColumn]);
        }
        List<String> text = new ArrayList<>(List.of("All successful runs of one dataset/threshold must return the same HUI set (SHA-256 digest)."));
        for (Map.Entry<String, Map<String, Set<String>>> g : groups.entrySet()) {
            Set<String> digests = new LinkedHashSet<>();
            g.getValue().values().forEach(digests::addAll);
            text.add((digests.size() <= 1 ? "AGREE  " : "DIFFER ") + g.getKey() + " " + g.getValue());
        }
        Files.write(report, text, StandardCharsets.UTF_8);
        System.out.println("Wrote " + report.getFileName() + ": " + text.stream().filter(t -> t.startsWith("DIFFER")).count() + " disagreement(s)");
    }

    /**
     * Append one CSV row; null values become empty cells.
     *
     * @param csv    file path
     * @param values cell values
     * @throws IOException if the file cannot be written
     */
    private static void append(Path csv, Object... values) throws IOException {
        StringBuilder line = new StringBuilder();
        for (Object value : values) {
            if (line.length() > 0) line.append(',');
            line.append(value == null ? "" : value);
        }
        Files.writeString(csv, line + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.APPEND);
    }

    /**
     * Record the settings and machine of the run.
     *
     * @param out      output folder
     * @param datasets datasets used
     * @param repeats  repeats per point
     * @param s        settings
     * @param parts    parts run
     * @throws IOException if the file cannot be written
     */
    private static void writeEnvironment(Path out, List<Dataset> datasets, int repeats, PaperExperiments.Settings s,
                                         Set<String> parts) throws IOException {
        List<String> text = new ArrayList<>();
        text.add("date=" + ZonedDateTime.now());
        text.add("java=" + System.getProperty("java.version") + " " + System.getProperty("java.vendor"));
        text.add("os=" + System.getProperty("os.name") + " " + System.getProperty("os.version"));
        text.add("processors=" + Runtime.getRuntime().availableProcessors());
        text.add("parts=" + parts + " repeats=" + repeats + " timeout_s=" + s.timeout() + " xmx=" + s.xmx() + " updates=" + s.updates());
        text.add("variants=" + VARIANTS);
        text.add("incremental_algorithms=" + INCREMENTAL + " (SUM-Safe with unbounded maxR: plain HUI task)");
        for (Dataset d : datasets)
            text.add(String.format(Locale.ROOT, "dataset %s: %s thresholds=%s incremental_min_util=%d",
                    d.name(), d.file(), Arrays.toString(d.thresholds()), d.incremental()));
        Files.write(out.resolve("environment.txt"), text, StandardCharsets.UTF_8);
    }
}
