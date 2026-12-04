package experiments;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Experiment client that repeats the experiments of Sect. 6 of Sra &amp; Chand (2024), "A
 * Reinduction-Based Approach for Efficient High Utility Itemset Mining from Incremental Datasets",
 * and writes one CSV per figure group. {@code scripts/plot_paper_figures.py} draws the figures.
 *
 * <table>
 *   <caption>Figure groups</caption>
 *   <tr><th>part</th><th>paper figures</th><th>what is measured</th></tr>
 *   <tr><td>threshold</td><td>16, 17</td><td>time / memory of ULB, SUM, m-SUM (+ SUM-Safe) for varying minimum utility</td></tr>
 *   <tr><td>items</td><td>18, 25</td><td>number of items with RC &gt;= 0 vs. items meeting minimum support; RC &gt;= 0 for W = 10, 50, 100, 150</td></tr>
 *   <tr><td>incremental</td><td>19-24</td><td>time / memory per insertion update of SUM (+ SUM-Safe) vs. FHM-Freq, EIHI, FHMDS, N-FHMDS</td></tr>
 *   <tr><td>window</td><td>26, 27</td><td>time / memory of SUM (+ SUM-Safe, m-SUM) for W = 10, 50, 100, 150</td></tr>
 * </table>
 *
 * <p>The paper's figures carry no panel captions; the four panels are read, from the x-axis ranges of
 * Figs. 19-24 (about 36.4K, 3.2K, 67.5K and 8.1K transactions), as Accidents, Chess, Connect and
 * Mushroom. Accidents is therefore cut to its first 36,400 transactions. The threshold ranges are
 * read from the x-axes of Figs. 16-17. Parameters the paper does not state (threshold of the
 * incremental figures, FHMDS k / window / batch size) are fixed in {@link #DATASETS} and in the
 * defaults below and are written to {@code environment.txt}.</p>
 *
 * <p>Every (algorithm, configuration) runs in a fresh JVM through {@link RunBaseline}. Each update
 * (each point of a figure) has a deadline ({@code timeout}, default 120 s); a point that exceeds
 * it is recorded as TIMEOUT and later points of that run are not attempted, as the paper omits
 * the trace of an algorithm that "does not finish executing".</p>
 *
 * <p>Usage: {@code PaperExperiments outputDir [parts=threshold,items,incremental,window]
 * [datasets=accidents,chess,connect,mushroom] [timeout=120] [xmx=4g] [W=150] [updates=5]
 * [minsupp=0.1] [k=100] [fhmdsWindow=2]}.</p>
 */
public final class PaperExperiments {
    /**
     * One dataset of the study.
     *
     * @param name          short name used in file names and figure titles
     * @param file          SPMF utility file in datasets/
     * @param limit         number of leading transactions used (0 = all)
     * @param thresholds    minimum utility values of Figs. 16-17
     * @param fixedMinUtil  minimum utility of the incremental and window figures
     */
    record Dataset(String name, String file, int limit, long[] thresholds, long fixedMinUtil) {
    }

    /** The four panels of the paper's figures, in panel order (a)-(d). */
    static final List<Dataset> DATASETS = List.of(
            new Dataset("accidents", "accidents_utility_spmf.txt", 36_400, range(500_000, 1_000_000, 100_000), 1_000_000),
            new Dataset("chess", "chess_utility_spmf.txt", 0, range(400_000, 1_000_000, 100_000), 700_000),
            new Dataset("connect", "connect_utility_spmf.txt", 0, range(16_000_000, 20_000_000, 1_000_000), 18_000_000),
            new Dataset("mushroom", "mushroom_utility_spmf.txt", 0, range(400_000, 1_000_000, 100_000), 500_000));

    /** Algorithms of Figs. 16-17 (SUM-Safe added by this project). */
    static final List<String> THRESHOLD_ALGORITHMS = List.of("ulb-miner", "sum-original", "m-sum", "sum-safe");

    /** Algorithms of Figs. 19-24 (SUM-Safe added by this project). */
    static final List<String> INCREMENTAL_ALGORITHMS = List.of("sum-original", "sum-safe", "fhm-freq", "eihi", "fhmds", "fhmds-naive");

    /** Algorithms of Figs. 26-27 (SUM-Safe and m-SUM added by this project). */
    static final List<String> WINDOW_ALGORITHMS = List.of("sum-original", "sum-safe", "m-sum");

    /** Window sizes of Sect. 6.5. */
    static final int[] WINDOWS = {10, 50, 100, 150};

    /** Option names accepted by this client. */
    private static final Set<String> OPTIONS = Set.of(
            "parts", "datasets", "timeout", "xmx", "W", "updates", "minsupp", "k", "fhmdsWindow", "resume");

    /** Continue existing CSV files instead of starting over (option {@code resume}, default true). */
    private static boolean resume = true;

    /** Utility class; not instantiated. */
    private PaperExperiments() {
    }

    /**
     * Run the selected parts and write their CSV files.
     *
     * @param args output folder followed by key=value options
     * @throws Exception if an option is invalid or a file cannot be written
     */
    public static void main(String[] args) throws Exception {
        // Step 1: parse the options.
        if (args.length < 1) throw new IllegalArgumentException("paper outputDir [key=value ...]");
        Path out = Path.of(args[0]).toAbsolutePath().normalize();
        Map<String, String> o = new LinkedHashMap<>();
        for (String token : Arrays.copyOfRange(args, 1, args.length)) {
            int split = token.indexOf('=');
            if (split <= 0 || !OPTIONS.contains(token.substring(0, split)))
                throw new IllegalArgumentException("Unknown option " + token + "; accepted: " + OPTIONS);
            o.put(token.substring(0, split), token.substring(split + 1));
        }
        resume = Boolean.parseBoolean(o.getOrDefault("resume", "true"));
        Set<String> parts = new LinkedHashSet<>(List.of(o.getOrDefault("parts", "threshold,items,incremental,window").split(",")));
        for (String part : parts)
            if (!Set.of("threshold", "items", "incremental", "window").contains(part))
                throw new IllegalArgumentException("Unknown part " + part);
        Set<String> names = new LinkedHashSet<>(List.of(o.getOrDefault("datasets", "accidents,chess,connect,mushroom").split(",")));
        List<Dataset> datasets = new ArrayList<>();
        for (Dataset d : DATASETS) if (names.remove(d.name())) datasets.add(d);
        if (!names.isEmpty()) throw new IllegalArgumentException("Unknown dataset(s) " + names);
        Settings s = new Settings(Integer.parseInt(o.getOrDefault("timeout", "120")), o.getOrDefault("xmx", "4g"),
                Integer.parseInt(o.getOrDefault("W", "150")), Integer.parseInt(o.getOrDefault("updates", "5")),
                o.getOrDefault("minsupp", "0.1"), Integer.parseInt(o.getOrDefault("k", "100")),
                Integer.parseInt(o.getOrDefault("fhmdsWindow", "2")));
        if (s.timeout() < 1 || s.updates() < 1 || s.window() < 0) throw new IllegalArgumentException("timeout, updates must be positive; W >= 0");

        // Step 2: prepare the inputs (Accidents is cut to the prefix read from the figures).
        Files.createDirectories(out.resolve("data"));
        Files.createDirectories(out.resolve("logs"));
        Map<String, Path> inputs = new LinkedHashMap<>();
        for (Dataset d : datasets) inputs.put(d.name(), prepare(d, out.resolve("data")));
        writeEnvironment(out, s, datasets, inputs, parts);

        // Step 3: run the selected parts; each writes its CSV row by row.
        if (parts.contains("items")) itemCounts(out, s, datasets, inputs);
        if (parts.contains("threshold")) thresholds(out, s, datasets, inputs);
        if (parts.contains("incremental")) incremental(out, s, datasets, inputs);
        if (parts.contains("window")) windows(out, s, datasets, inputs);
        if (parts.contains("threshold")) agreement(out);
        System.out.println("Done. CSV files in " + out + "; draw them with: python scripts/plot_paper_figures.py " + out);
    }

    /**
     * Settings shared by all parts.
     *
     * @param timeout     deadline of one update / point, in seconds
     * @param xmx         heap limit of every child JVM
     * @param window      reinduction window W of Figs. 16-24
     * @param updates     number of equal insertion updates of Figs. 18-24
     * @param minsupp     relative minimum support of FHM-Freq and Fig. 18
     * @param k           k of FHMDS / N-FHMDS (top-k)
     * @param fhmdsWindow number of batches in one FHMDS sliding window
     */
    record Settings(int timeout, String xmx, int window, int updates, String minsupp, int k, int fhmdsWindow) {
    }

    /**
     * Figs. 16-17: every threshold x algorithm, one JVM each, W = window.
     *
     * @param out      output folder
     * @param s        settings
     * @param datasets datasets to run
     * @param inputs   prepared input file of each dataset
     * @throws Exception if a run cannot be started or the CSV cannot be written
     */
    private static void thresholds(Path out, Settings s, List<Dataset> datasets, Map<String, Path> inputs) throws Exception {
        Path csv = header(out.resolve("fig16_17_threshold.csv"), "dataset,min_utility,algorithm,status,time_ms,peak_mb,hui,digest,task", true);
        for (Dataset d : datasets) {
            for (String algorithm : THRESHOLD_ALGORITHMS) {
                // From the highest (easiest) threshold down: once an algorithm misses the deadline,
                // lower thresholds (more HUIs, more work) are recorded as SKIPPED instead of waiting again.
                boolean failed = false;
                long[] descending = d.thresholds().clone();
                Arrays.sort(descending);
                for (int i = descending.length - 1; i >= 0; i--) {
                    long minUtil = descending[i];
                    String previous = done(csv, d.name(), minUtil, algorithm);
                    if (previous != null) { failed |= !previous.equals("OK"); continue; } // resume: keep earlier result
                    if (failed) {
                        append(csv, d.name(), minUtil, algorithm, "SKIPPED", "", "", "", "", "");
                        continue;
                    }
                    // One point = one JVM; the deadline applies to the single update.
                    Run run = child(out, d.name() + "-" + minUtil + "-" + algorithm, algorithm, inputs.get(d.name()), minUtil,
                            s, List.of("maxR=" + s.window()), 1);
                    append(csv, d.name(), minUtil, algorithm, run.status(), run.result().get("total_ms"),
                            run.result().get("peak_heap_mb"), run.result().get("hui"), run.result().get("digest"), run.result().get("task"));
                    failed = !run.status().equals("OK");
                }
            }
        }
    }

    /**
     * Figs. 19-24: insertion updates of equal size, per-update time / memory, W = window.
     *
     * @param out      output folder
     * @param s        settings
     * @param datasets datasets to run
     * @param inputs   prepared input file of each dataset
     * @throws Exception if a run cannot be started or the CSV cannot be written
     */
    private static void incremental(Path out, Settings s, List<Dataset> datasets, Map<String, Path> inputs) throws Exception {
        Path csv = header(out.resolve("fig19_24_incremental.csv"), "dataset,min_utility,algorithm,update,transactions,status,time_ms,peak_mb,hui", true);
        for (Dataset d : datasets) {
            int n = countTransactions(inputs.get(d.name()));
            // FHMDS batches: half an update, so that every update closes a sliding window of fhmdsWindow batches.
            int fhmdsBatch = Math.max(1, n / (s.updates() * s.fhmdsWindow()));
            for (String algorithm : INCREMENTAL_ALGORITHMS) {
                if (done(csv, d.name(), d.fixedMinUtil(), algorithm) != null) continue; // resume
                List<String> extra = new ArrayList<>(List.of("batches=" + s.updates()));
                if (algorithm.startsWith("sum")) extra.add("maxR=" + s.window());
                if (algorithm.equals("fhm-freq")) extra.add("minsupp=" + s.minsupp());
                if (algorithm.startsWith("fhmds")) {
                    extra.add("k=" + s.k());
                    extra.add("window=" + s.fhmdsWindow());
                    extra.add("batchSize=" + fhmdsBatch);
                }
                Run run = child(out, d.name() + "-inc-" + algorithm, algorithm, inputs.get(d.name()), d.fixedMinUtil(), s, extra, s.updates());
                // One CSV row per update point, including the point that timed out (if any).
                for (Map<String, String> update : run.updates())
                    append(csv, d.name(), d.fixedMinUtil(), algorithm, update.get("index"), update.get("transactions"),
                            update.get("status"), update.get("ms"), update.get("peak_mb"), update.get("hui"));
                if (run.updates().isEmpty()) append(csv, d.name(), d.fixedMinUtil(), algorithm, "", "", run.status(), "", "", "");
            }
        }
    }

    /**
     * Figs. 26-27: single run on the whole dataset for W = 10, 50, 100, 150.
     *
     * @param out      output folder
     * @param s        settings
     * @param datasets datasets to run
     * @param inputs   prepared input file of each dataset
     * @throws Exception if a run cannot be started or the CSV cannot be written
     */
    private static void windows(Path out, Settings s, List<Dataset> datasets, Map<String, Path> inputs) throws Exception {
        Path csv = header(out.resolve("fig26_27_window.csv"), "dataset,min_utility,window,algorithm,status,time_ms,peak_mb,hui,digest", true);
        for (Dataset d : datasets) {
            for (String algorithm : WINDOW_ALGORITHMS) {
                // Increasing W keeps more items active (more work): after a missed deadline, larger W is SKIPPED.
                boolean failed = false;
                for (int w : WINDOWS) {
                    String previous = done(csv, d.name(), d.fixedMinUtil(), w, algorithm);
                    if (previous != null) { failed |= !previous.equals("OK"); continue; } // resume
                    if (failed) {
                        append(csv, d.name(), d.fixedMinUtil(), w, algorithm, "SKIPPED", "", "", "", "");
                        continue;
                    }
                    Run run = child(out, d.name() + "-W" + w + "-" + algorithm, algorithm, inputs.get(d.name()), d.fixedMinUtil(),
                            s, List.of("maxR=" + w), 1);
                    append(csv, d.name(), d.fixedMinUtil(), w, algorithm, run.status(), run.result().get("total_ms"),
                            run.result().get("peak_heap_mb"), run.result().get("hui"), run.result().get("digest"));
                    failed = !run.status().equals("OK");
                }
            }
        }
    }

    /**
     * Figs. 18 and 25: item counts after every update (no mining, computed in this JVM).
     * For each cumulative prefix: distinct items seen, items with RC &gt;= 0 for every W in
     * {@link #WINDOWS} and for the main W, and items whose support reaches minsupp.
     *
     * @param out      output folder
     * @param s        settings
     * @param datasets datasets to run
     * @param inputs   prepared input file of each dataset
     * @throws IOException if a file cannot be read or written
     */
    private static void itemCounts(Path out, Settings s, List<Dataset> datasets, Map<String, Path> inputs) throws IOException {
        StringBuilder head = new StringBuilder("dataset,update,transactions,distinct_items,support_items");
        for (int w : WINDOWS) head.append(",rc_items_W").append(w);
        head.append(",rc_items_main_W");
        Path csv = header(out.resolve("fig18_25_items.csv"), head.toString(), false); // cheap: always recomputed
        double minsupp = Double.parseDouble(s.minsupp());
        for (Dataset d : datasets) {
            List<int[]> transactions = readItems(inputs.get(d.name()));
            int n = transactions.size();
            Map<Integer, Integer> lastTid = new HashMap<>(), support = new HashMap<>();
            int read = 0;
            for (int u = 1; u <= s.updates(); u++) {
                // Step 1: scan the transactions of this update and update last TID / support.
                int end = (int) ((long) n * u / s.updates());
                for (; read < end; read++)
                    for (int item : transactions.get(read)) {
                        lastTid.put(item, read + 1);
                        support.merge(item, 1, Integer::sum);
                    }
                // Step 2: count items per condition on the cumulative prefix D_u.
                final int size = end;
                long supportItems = support.values().stream().filter(c -> c >= Math.ceil(minsupp * size)).count();
                List<Object> row = new ArrayList<>(List.of(d.name(), u, end, lastTid.size(), supportItems));
                for (int w : WINDOWS) row.add(activeItems(lastTid, size, w));
                row.add(activeItems(lastTid, size, s.window()));
                append(csv, row.toArray());
            }
            System.out.println("[items] " + d.name() + " done");
        }
    }

    /**
     * Count items whose reinduction counter {@code W - (N - lastTid)} is non-negative.
     *
     * @param lastTid last TID of every item
     * @param n       number of transactions read
     * @param w       window W
     * @return number of active items
     */
    private static long activeItems(Map<Integer, Integer> lastTid, int n, int w) {
        return lastTid.values().stream().filter(last -> w - (n - last) >= 0).count();
    }

    /**
     * Result of one child JVM.
     *
     * @param status  OK, TIMEOUT, OOM or ERROR
     * @param result  fields of the RESULT line (empty unless the whole run finished)
     * @param updates fields of every UPDATE line, in order
     */
    record Run(String status, Map<String, String> result, List<Map<String, String>> updates) {
    }

    /**
     * Run {@link RunBaseline} in a new JVM with a per-update deadline and parse its output.
     *
     * @param out        output folder (logs/ and a temporary work folder are used)
     * @param tag        unique name of this run
     * @param algorithm  algorithm name
     * @param input      dataset file
     * @param minUtility absolute threshold
     * @param s          settings (deadline, heap)
     * @param extra      extra RunBaseline options
     * @param updates    number of updates (the overall limit is updates x deadline + 60 s)
     * @return status, final result and per-update records
     * @throws Exception if the process cannot be started or its log cannot be read
     */
    static Run child(Path out, String tag, String algorithm, Path input, long minUtility, Settings s,
                             List<String> extra, int updates) throws Exception {
        // Step 1: build the command with the same JDK and class path as this process.
        Path work = out.resolve("work").resolve(tag);
        Path log = out.resolve("logs").resolve(tag + ".log");
        List<String> command = new ArrayList<>(List.of(ProcessHandle.current().info().command().orElse("java"),
                "-Xmx" + s.xmx(), "-cp", System.getProperty("java.class.path"), "experiments.RunBaseline",
                algorithm, input.toString(), work.toString(), Long.toString(minUtility), "updateTimeout=" + s.timeout()));
        command.addAll(extra);
        System.out.printf(Locale.ROOT, "[%s] minUtil=%d ... ", tag, minUtility);
        System.out.flush();

        // Step 2: run it; the watchdog inside the child enforces the per-update deadline,
        // the outer limit only guards against a child that hangs outside an update.
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean finished = process.waitFor((long) s.timeout() * updates + 60, TimeUnit.SECONDS);
        if (!finished) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
        }

        // Step 3: parse UPDATE, STATS (search counters of the last update) and RESULT lines.
        String text = Files.readString(log, StandardCharsets.UTF_8);
        List<Map<String, String>> updateRows = new ArrayList<>();
        Map<String, String> result = new LinkedHashMap<>();
        Map<String, String> stats = new LinkedHashMap<>();
        for (String line : text.lines().toList()) {
            if (line.startsWith("UPDATE ")) updateRows.add(fields(line.substring(7)));
            if (line.startsWith("STATS ")) stats = fields(line.substring(6));
            if (line.startsWith("RESULT ")) result = fields(line.substring(7));
        }
        if (!result.isEmpty()) result.putAll(stats);
        String status;
        if (finished && process.exitValue() == 0 && !result.isEmpty()) status = "OK";
        else if (!finished || (finished && process.exitValue() == RunBaseline.TIMEOUT_EXIT)) status = "TIMEOUT";
        else status = text.contains("OutOfMemoryError") ? "OOM" : "ERROR";
        // An update that was cut by OOM/ERROR is recorded too, so the figure shows where the trace stops.
        if (!status.equals("OK") && updateRows.stream().noneMatch(u -> !"OK".equals(u.get("status"))))
            updateRows.add(new LinkedHashMap<>(Map.of("index", Integer.toString(updateRows.size() + 1), "status", status)));
        System.out.println(status + (result.containsKey("total_ms") ? " " + result.get("total_ms") + " ms" : ""));

        // Step 4: delete the HUI files, which can be very large.
        deleteTree(work);
        return new Run(status, result, updateRows);
    }

    /**
     * Compare the HUI digests of Figs. 16-17 per dataset and threshold and write agreement.txt.
     * Runs with the same task (e.g. active-items-W150) must return identical HUI sets.
     *
     * @param out output folder holding fig16_17_threshold.csv
     * @throws IOException if a file cannot be read or written
     */
    private static void agreement(Path out) throws IOException {
        List<String> rows = Files.readAllLines(out.resolve("fig16_17_threshold.csv"), StandardCharsets.UTF_8);
        Map<String, Map<String, String>> groups = new TreeMap<>();
        for (String row : rows.subList(1, rows.size())) {
            String[] f = row.split(",", -1);
            if (!"OK".equals(f[3])) continue;
            groups.computeIfAbsent(f[0] + " minUtil=" + f[1] + " task=" + f[8], k -> new TreeMap<>()).put(f[2], f[7] + " hui=" + f[6]);
        }
        List<String> text = new ArrayList<>();
        text.add("Figs. 16-17: HUI sets per dataset/threshold/task (digest = SHA-256 of sorted itemsets + utilities).");
        text.add("Within one task all algorithms must return the same digest; DIFFER marks a disagreement.");
        for (Map.Entry<String, Map<String, String>> group : groups.entrySet()) {
            Set<String> digests = new LinkedHashSet<>();
            for (String value : group.getValue().values()) digests.add(value.split(" ")[0]);
            text.add((digests.size() <= 1 ? "AGREE  " : "DIFFER ") + group.getKey() + " " + group.getValue());
        }
        Files.write(out.resolve("agreement.txt"), text, StandardCharsets.UTF_8);
    }

    /**
     * Copy the dataset, or its first {@code limit} transactions, into the data folder.
     *
     * @param d    dataset description
     * @param data destination folder
     * @return path of the file to mine
     * @throws IOException if the file cannot be read or written
     */
    static Path prepare(Dataset d, Path data) throws IOException {
        Path source = Path.of("datasets", d.file()).toAbsolutePath();
        if (!Files.isRegularFile(source)) throw new IllegalArgumentException("Missing dataset " + source);
        if (d.limit() == 0) return source;
        Path target = data.resolve(d.name() + "_" + d.limit() + ".txt");
        try (BufferedReader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8);
             BufferedWriter writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            // Keep only the first `limit` transaction lines.
            int kept = 0;
            for (String line; kept < d.limit() && (line = reader.readLine()) != null; ) {
                if (line.isEmpty() || "#%@".indexOf(line.charAt(0)) >= 0) continue;
                writer.write(line);
                writer.newLine();
                kept++;
            }
        }
        return target;
    }

    /**
     * Read the item identifiers of every transaction.
     *
     * @param input SPMF utility file
     * @return one int array of item IDs per transaction
     * @throws IOException if the file cannot be read
     */
    private static List<int[]> readItems(Path input) throws IOException {
        List<int[]> result = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(input, StandardCharsets.UTF_8)) {
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.isEmpty() || "#%@".indexOf(line.charAt(0)) >= 0) continue;
                result.add(Arrays.stream(line.substring(0, line.indexOf(':')).trim().split("\\s+")).mapToInt(Integer::parseInt).toArray());
            }
        }
        return result;
    }

    /**
     * Count transaction lines of a file.
     *
     * @param input SPMF utility file
     * @return number of transactions
     * @throws IOException if the file cannot be read
     */
    private static int countTransactions(Path input) throws IOException {
        try (Stream<String> lines = Files.lines(input, StandardCharsets.UTF_8)) {
            return (int) lines.filter(l -> !l.isEmpty() && "#%@".indexOf(l.charAt(0)) < 0).count();
        }
    }

    /**
     * Parse {@code key=value} pairs separated by spaces.
     *
     * @param text text after the UPDATE / RESULT keyword
     * @return parsed fields in order
     */
    private static Map<String, String> fields(String text) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String pair : text.trim().split(" ")) {
            int split = pair.indexOf('=');
            if (split > 0) map.put(pair.substring(0, split), pair.substring(split + 1));
        }
        return map;
    }

    /**
     * Prepare a CSV file. With resume enabled and an existing file with the same header, the file is
     * kept so that finished configurations are not run again; otherwise it is (re)created.
     *
     * @param csv        file path
     * @param header     comma-separated column names
     * @param resumable  whether this CSV may be continued
     * @return the same path
     * @throws IOException if the file cannot be read or written
     */
    private static Path header(Path csv, String header, boolean resumable) throws IOException {
        if (resumable && resume && Files.exists(csv)) {
            List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
            if (!lines.isEmpty() && lines.get(0).equals(header)) {
                System.out.println("Resume: keeping " + (lines.size() - 1) + " rows of " + csv.getFileName());
                return csv;
            }
        }
        Files.writeString(csv, header + System.lineSeparator(), StandardCharsets.UTF_8);
        return csv;
    }

    /**
     * Look up an already recorded configuration (resume support).
     *
     * @param csv  CSV file whose first columns are the key
     * @param keys values of the first {@code keys.length} columns
     * @return the next column of the first matching row (the status, or the update number), or null if absent
     * @throws IOException if the file cannot be read
     */
    private static String done(Path csv, Object... keys) throws IOException {
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        for (String line : lines.subList(1, lines.size())) {
            String[] f = line.split(",", -1);
            if (f.length <= keys.length) continue;
            boolean match = true;
            for (int i = 0; i < keys.length && match; i++) match = f[i].equals(String.valueOf(keys[i]));
            if (match) return f[keys.length];
        }
        return null;
    }

    /**
     * Append one CSV row; null values are written as empty cells.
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
     * Record the settings and machine details used for the run.
     *
     * @param out      output folder
     * @param s        settings
     * @param datasets datasets
     * @param inputs   prepared input files
     * @param parts    selected parts
     * @throws IOException if the file cannot be written
     */
    private static void writeEnvironment(Path out, Settings s, List<Dataset> datasets, Map<String, Path> inputs,
                                         Set<String> parts) throws IOException {
        List<String> text = new ArrayList<>();
        text.add("date=" + ZonedDateTime.now());
        text.add("java=" + System.getProperty("java.version") + " " + System.getProperty("java.vendor"));
        text.add("os=" + System.getProperty("os.name") + " " + System.getProperty("os.version"));
        text.add("processors=" + Runtime.getRuntime().availableProcessors());
        text.add("parts=" + parts);
        text.add("settings=" + s);
        for (Dataset d : datasets)
            text.add("dataset " + d.name() + ": file=" + inputs.get(d.name()) + " transactions=" + countTransactions(inputs.get(d.name()))
                    + " fig16_thresholds=" + Arrays.toString(d.thresholds()) + " fixed_min_util=" + d.fixedMinUtil());
        text.add("deadline: each update/point is stopped after timeout seconds (watchdog inside the child JVM)");
        text.add("memory: sampled peak used heap per update (tools.PeakHeapSampler); time: wall clock of the update");
        Files.write(out.resolve("environment.txt"), text, StandardCharsets.UTF_8);
    }

    /**
     * Build an inclusive arithmetic range.
     *
     * @param from first value
     * @param to   last value
     * @param step positive step
     * @return values from, from+step, ..., to
     */
    private static long[] range(long from, long to, long step) {
        List<Long> values = new ArrayList<>();
        for (long v = from; v <= to; v += step) values.add(v);
        return values.stream().mapToLong(Long::longValue).toArray();
    }

    /**
     * Delete a folder tree; a missing folder is ignored.
     *
     * @param root folder to delete
     * @throws IOException if a file cannot be deleted
     */
    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Collections.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
