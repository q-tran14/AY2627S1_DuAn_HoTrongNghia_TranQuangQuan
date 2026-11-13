package experiments;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Experiment client that benchmarks several algorithms on one dataset over several thresholds.
 *
 * <p>Each (threshold, algorithm, repeat) is executed by {@link RunBaseline} in a NEW JVM with the
 * same heap limit, so one run cannot warm up or pollute the heap of another. The order of the
 * algorithms is shuffled per repeat with a fixed seed. Runs that exceed the timeout are killed and
 * recorded as TIMEOUT; an OutOfMemoryError is recorded as OOM.</p>
 *
 * <p>Usage: {@code BenchmarkBaselines outputDir input percent[,percent...] algorithm[,algorithm...] [key=value ...]}.
 * Thresholds are percentages of the total database utility (sum of transaction utilities), as in
 * the SPMF documentation; the absolute value is {@code ceil(total * percent / 100)}.
 * Benchmark options: {@code repeats=N} (default 3), {@code timeout=SECONDS} (default 600),
 * {@code xmx=SIZE} (child heap, default 2g), {@code seed=N} (default 20261112),
 * {@code keepOutputs=true|false} (default false: HUI files are deleted after their digest is taken).
 * Every other key=value is forwarded unchanged to RunBaseline (for example batches=4, maxR=..., minsupp=...).</p>
 *
 * <p>Outputs in outputDir: {@code runs.csv} (one row per run), {@code summary.csv} (medians per
 * threshold and algorithm), {@code agreement.txt} (whether algorithms solving the same task returned
 * the same HUI set), {@code environment.txt} and {@code logs/} with the console output of every run.</p>
 */
public final class BenchmarkBaselines {
    /** Option names consumed by this client; all other options are forwarded to RunBaseline. */
    private static final Set<String> OWN_OPTIONS = Set.of("repeats", "timeout", "xmx", "seed", "keepOutputs");

    /** Column header of runs.csv. */
    private static final String RUNS_HEADER =
            "dataset,transactions,total_utility,percent,min_utility,algorithm,repeat,status,exit_code,"
            + "hui,digest,comparable,total_ms,update_ms,peak_heap_mb,batches";

    /** Utility class; not instantiated. */
    private BenchmarkBaselines() {
    }

    /**
     * Run the benchmark grid and write runs.csv, summary.csv and agreement.txt.
     *
     * @param args outputDir, input, comma-separated percents, comma-separated algorithms, then options
     * @throws Exception if the arguments are invalid or a file cannot be written
     */
    public static void main(String[] args) throws Exception {
        // Step 1: parse positional arguments.
        if (args.length < 4)
            throw new IllegalArgumentException("benchmark outputDir input percent[,percent...] algorithm[,algorithm...] [key=value ...]");
        Path outputDir = Path.of(args[0]).toAbsolutePath().normalize();
        Path input = Path.of(args[1]).toAbsolutePath().normalize();
        if (!Files.isRegularFile(input)) throw new IllegalArgumentException("Input not found: " + input);
        List<BigDecimal> percents = new ArrayList<>();
        for (String token : args[2].split(",")) {
            BigDecimal percent = new BigDecimal(token.trim());
            if (percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0)
                throw new IllegalArgumentException("Percent must be in (0,100]: " + token);
            percents.add(percent);
        }
        List<String> algorithms = new ArrayList<>(new LinkedHashSet<>(Arrays.asList(args[3].toLowerCase(Locale.ROOT).split(","))));
        for (String algorithm : algorithms)
            if (!RunBaseline.ALGORITHMS.contains(algorithm))
                throw new IllegalArgumentException("Unknown algorithm " + algorithm + "; choose " + RunBaseline.ALGORITHMS);

        // Step 2: split options into benchmark options and options forwarded to RunBaseline.
        Map<String, String> own = new LinkedHashMap<>();
        List<String> forwarded = new ArrayList<>();
        for (String token : Arrays.copyOfRange(args, 4, args.length)) {
            int split = token.indexOf('=');
            if (split <= 0) throw new IllegalArgumentException("Option must be key=value: " + token);
            if (OWN_OPTIONS.contains(token.substring(0, split))) own.put(token.substring(0, split), token.substring(split + 1));
            else forwarded.add(token);
        }
        RunBaseline.parseOptions(forwarded.toArray(String[]::new)); // fail early on a misspelled option
        int repeats = Integer.parseInt(own.getOrDefault("repeats", "3"));
        long timeoutSeconds = Long.parseLong(own.getOrDefault("timeout", "600"));
        String xmx = own.getOrDefault("xmx", "2g");
        long seed = Long.parseLong(own.getOrDefault("seed", "20261112"));
        boolean keepOutputs = Boolean.parseBoolean(own.getOrDefault("keepOutputs", "false"));
        if (repeats < 1 || timeoutSeconds < 1) throw new IllegalArgumentException("repeats and timeout must be positive");

        // Step 3: measure the dataset once (transaction count, total utility, hash).
        long[] stats = datasetStats(input);
        long transactions = stats[0];
        long totalUtility = stats[1];
        if (totalUtility <= 0) throw new IllegalArgumentException("Input has no positive utility");
        String dataset = input.getFileName().toString();
        Files.createDirectories(outputDir.resolve("logs"));
        writeEnvironment(outputDir, input, transactions, totalUtility, xmx, timeoutSeconds, repeats, seed, forwarded);

        // Step 4: run the grid; every run is a separate JVM.
        List<Map<String, String>> rows = new ArrayList<>();
        Path runsCsv = outputDir.resolve("runs.csv");
        Files.writeString(runsCsv, RUNS_HEADER + System.lineSeparator(), StandardCharsets.UTF_8);
        Random random = new Random(seed);
        for (BigDecimal percent : percents) {
            long minUtility = absoluteThreshold(percent, totalUtility);
            for (int repeat = 1; repeat <= repeats; repeat++) {
                // Shuffle the algorithm order so that a systematic order effect is not mistaken for speed.
                List<String> order = new ArrayList<>(algorithms);
                Collections.shuffle(order, random);
                for (String algorithm : order) {
                    String tag = String.format(Locale.ROOT, "p%s-%s-r%d", percent.toPlainString(), algorithm, repeat);
                    System.out.printf(Locale.ROOT, "[%s] %s minUtil=%d ... ", tag, dataset, minUtility);
                    Map<String, String> result = runChild(outputDir, tag, algorithm, input, minUtility, forwarded, xmx, timeoutSeconds, keepOutputs);
                    // Add the grid coordinates to the measured values.
                    result.put("dataset", dataset);
                    result.put("transactions", Long.toString(transactions));
                    result.put("total_utility", Long.toString(totalUtility));
                    result.put("percent", percent.toPlainString());
                    result.put("min_utility", Long.toString(minUtility));
                    result.put("algorithm", algorithm);
                    result.put("repeat", Integer.toString(repeat));
                    rows.add(result);
                    appendRow(runsCsv, result);
                    System.out.println(result.get("status") + " " + result.getOrDefault("total_ms", "") + " ms");
                }
            }
        }

        // Step 5: aggregate and check agreement.
        writeSummary(outputDir.resolve("summary.csv"), rows);
        boolean agree = writeAgreement(outputDir.resolve("agreement.txt"), rows);
        System.out.println("Wrote " + runsCsv + ", summary.csv, agreement.txt");
        System.out.println(agree ? "Agreement: all comparable algorithms returned identical HUI sets"
                : "Agreement: DIFFERENCES found, see agreement.txt");
    }

    /**
     * Convert a percentage of the total utility into an absolute threshold, rounding up.
     *
     * @param percent      percentage in (0,100]
     * @param totalUtility total utility of the database
     * @return {@code max(1, ceil(total * percent / 100))}
     */
    static long absoluteThreshold(BigDecimal percent, long totalUtility) {
        BigDecimal value = BigDecimal.valueOf(totalUtility).multiply(percent)
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.CEILING);
        return Math.max(1, value.longValueExact());
    }

    /**
     * Scan the database once: count transactions and sum the transaction-utility field.
     *
     * @param input SPMF utility database
     * @return {transactionCount, totalUtility}
     * @throws IOException if the file cannot be read
     */
    static long[] datasetStats(Path input) throws IOException {
        long transactions = 0, total = 0;
        try (BufferedReader reader = Files.newBufferedReader(input, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                // Skip blank and metadata lines, as the SPMF readers do.
                if (line.isEmpty() || "#%@".indexOf(line.charAt(0)) >= 0) continue;
                String[] fields = line.split(":");
                if (fields.length != 3) throw new IllegalArgumentException("Malformed transaction: " + line);
                total = Math.addExact(total, Long.parseLong(fields[1].trim()));
                transactions++;
            }
        }
        return new long[]{transactions, total};
    }

    /**
     * Run one configuration in a child JVM and parse its RESULT line.
     *
     * @param outputDir      benchmark output folder
     * @param tag            unique name of the run, used for its log and work folder
     * @param algorithm      algorithm name
     * @param input          dataset
     * @param minUtility     absolute threshold
     * @param forwarded      options forwarded to RunBaseline
     * @param xmx            heap limit of the child JVM
     * @param timeoutSeconds wall-clock limit of the child
     * @param keepOutputs    keep the child's HUI files instead of deleting them
     * @return measured fields (status, hui, digest, times, memory, ...)
     * @throws Exception if the child cannot be started or its log cannot be read
     */
    static Map<String, String> runChild(Path outputDir, String tag, String algorithm, Path input, long minUtility,
                                                List<String> forwarded, String xmx, long timeoutSeconds,
                                                boolean keepOutputs) throws Exception {
        // Step 1: build the command line with the same JDK and class path as this process.
        Path work = outputDir.resolve("work").resolve(tag);
        Path log = outputDir.resolve("logs").resolve(tag + ".log");
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> command = new ArrayList<>(List.of(java, "-Xmx" + xmx, "-cp", System.getProperty("java.class.path"),
                "experiments.RunBaseline", algorithm, input.toString(), work.toString(), Long.toString(minUtility)));
        command.addAll(forwarded);

        // Step 2: start the child, sending its stdout+stderr to the log file (no pipe can fill up).
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        Map<String, String> result = new LinkedHashMap<>();
        if (!finished) {
            // Step 3a: kill the whole process tree on timeout.
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
            result.put("status", "TIMEOUT");
            result.put("exit_code", "");
        } else {
            // Step 3b: parse the RESULT line, or classify the failure.
            result.put("exit_code", Integer.toString(process.exitValue()));
            String text = Files.readString(log, StandardCharsets.UTF_8);
            String resultLine = text.lines().filter(l -> l.startsWith("RESULT ")).reduce((a, b) -> b).orElse(null);
            if (process.exitValue() == 0 && resultLine != null) {
                for (String pair : resultLine.substring(7).split(" ")) {
                    int split = pair.indexOf('=');
                    if (split > 0) result.put(pair.substring(0, split), pair.substring(split + 1));
                }
            } else {
                result.put("status", text.contains("OutOfMemoryError") ? "OOM" : "ERROR");
            }
        }
        // Step 4: delete the HUI files unless asked to keep them (they can be very large).
        if (!keepOutputs) deleteTree(work);
        return result;
    }

    /**
     * Append one row to runs.csv in the column order of {@link #RUNS_HEADER}.
     *
     * @param csv runs.csv path
     * @param row measured and grid fields
     * @throws IOException if the file cannot be written
     */
    private static void appendRow(Path csv, Map<String, String> row) throws IOException {
        StringBuilder line = new StringBuilder();
        for (String column : RUNS_HEADER.split(",")) {
            if (line.length() > 0) line.append(',');
            line.append(row.getOrDefault(column, ""));
        }
        Files.writeString(csv, line + System.lineSeparator(), StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
    }

    /**
     * Write per-(percent, algorithm) medians of time and memory over successful repeats.
     *
     * @param csv  summary.csv path
     * @param rows all run rows
     * @throws IOException if the file cannot be written
     */
    private static void writeSummary(Path csv, List<Map<String, String>> rows) throws IOException {
        // Group rows by threshold and algorithm, keeping the grid order.
        Map<String, List<Map<String, String>>> groups = new LinkedHashMap<>();
        for (Map<String, String> row : rows) groups.computeIfAbsent(row.get("percent") + "," + row.get("algorithm"), k -> new ArrayList<>()).add(row);
        List<String> out = new ArrayList<>();
        out.add("dataset,percent,min_utility,algorithm,ok_runs,runs,statuses,hui,median_total_ms,min_total_ms,max_total_ms,median_peak_heap_mb");
        for (List<Map<String, String>> group : groups.values()) {
            // Collect successful measurements only; failures are listed in the statuses column.
            List<Double> times = new ArrayList<>(), memory = new ArrayList<>();
            Set<String> statuses = new LinkedHashSet<>(), huis = new LinkedHashSet<>();
            for (Map<String, String> row : group) {
                statuses.add(row.get("status"));
                if ("OK".equals(row.get("status"))) {
                    times.add(Double.parseDouble(row.get("total_ms")));
                    memory.add(Double.parseDouble(row.get("peak_heap_mb")));
                    huis.add(row.get("hui"));
                }
            }
            Map<String, String> first = group.get(0);
            out.add(String.join(",", first.get("dataset"), first.get("percent"), first.get("min_utility"), first.get("algorithm"),
                    Integer.toString(times.size()), Integer.toString(group.size()), String.join("|", statuses),
                    String.join("|", huis), fmt(median(times)), fmt(times.isEmpty() ? Double.NaN : Collections.min(times)),
                    fmt(times.isEmpty() ? Double.NaN : Collections.max(times)), fmt(median(memory))));
        }
        Files.write(csv, out, StandardCharsets.UTF_8);
    }

    /**
     * Compare HUI digests of algorithms that solve the same task, per threshold.
     *
     * @param file agreement.txt path
     * @param rows all run rows
     * @return true if every threshold has at most one distinct digest among comparable successful runs
     * @throws IOException if the file cannot be written
     */
    private static boolean writeAgreement(Path file, List<Map<String, String>> rows) throws IOException {
        boolean allAgree = true;
        List<String> out = new ArrayList<>();
        out.add("Algorithms with comparable=true solve the same task (all itemsets with utility >= min_utility on");
        out.add("the cumulative database); their canonical HUI sets (sorted items + utility) must be identical.");
        out.add("comparable=false runs (sum-original, fhm-freq, fhmds*, SUM-Safe with paper policy or small maxR) are listed for information.");
        Map<String, Map<String, Set<String>>> byPercent = new LinkedHashMap<>();
        for (Map<String, String> row : rows) {
            if (!"OK".equals(row.get("status"))) continue;
            String label = row.get("algorithm") + ("true".equals(row.get("comparable")) ? "" : " (not comparable)");
            byPercent.computeIfAbsent(row.get("percent"), k -> new TreeMap<>())
                    .computeIfAbsent(label, k -> new LinkedHashSet<>()).add(row.get("digest") + " hui=" + row.get("hui"));
        }
        for (Map.Entry<String, Map<String, Set<String>>> entry : byPercent.entrySet()) {
            // Distinct digests among comparable algorithms decide the verdict for this threshold.
            Set<String> digests = new LinkedHashSet<>();
            for (Map.Entry<String, Set<String>> algorithm : entry.getValue().entrySet())
                if (!algorithm.getKey().contains("(not comparable)")) digests.addAll(algorithm.getValue());
            boolean agree = digests.size() <= 1;
            allAgree &= agree;
            out.add("");
            out.add("percent=" + entry.getKey() + ": " + (agree ? "AGREE" : "DIFFER"));
            for (Map.Entry<String, Set<String>> algorithm : entry.getValue().entrySet())
                out.add("  " + algorithm.getKey() + ": " + String.join(", ", algorithm.getValue()));
        }
        Files.write(file, out, StandardCharsets.UTF_8);
        return allAgree;
    }

    /**
     * Record the software/hardware context needed to interpret the measurements.
     *
     * @param outputDir      benchmark output folder
     * @param input          dataset
     * @param transactions   number of transactions
     * @param totalUtility   total database utility
     * @param xmx            child heap limit
     * @param timeoutSeconds child time limit
     * @param repeats        repeats per configuration
     * @param seed           shuffle seed
     * @param forwarded      options forwarded to every run
     * @throws Exception if the file cannot be hashed or written
     */
    private static void writeEnvironment(Path outputDir, Path input, long transactions, long totalUtility, String xmx,
                                         long timeoutSeconds, int repeats, long seed, List<String> forwarded) throws Exception {
        List<String> out = new ArrayList<>();
        out.add("date=" + ZonedDateTime.now());
        out.add("java.version=" + System.getProperty("java.version"));
        out.add("java.vendor=" + System.getProperty("java.vendor"));
        out.add("os=" + System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch"));
        out.add("available_processors=" + Runtime.getRuntime().availableProcessors());
        out.add("child_xmx=" + xmx);
        out.add("timeout_seconds=" + timeoutSeconds);
        out.add("repeats=" + repeats);
        out.add("shuffle_seed=" + seed);
        out.add("forwarded_options=" + String.join(" ", forwarded));
        out.add("input=" + input);
        out.add("input_sha256=" + sha256(input));
        out.add("transactions=" + transactions);
        out.add("total_utility=" + totalUtility);
        out.add("memory=sampled peak of used heap (Runtime total-free) every sampleMs, see tools.PeakHeapSampler");
        out.add("time=wall clock around the algorithm calls inside the child JVM; excludes JVM start-up and batch-file preparation");
        Files.write(outputDir.resolve("environment.txt"), out, StandardCharsets.UTF_8);
    }

    /**
     * Compute the SHA-256 of a file.
     *
     * @param file file to hash
     * @return lowercase hexadecimal digest
     * @throws Exception if the file cannot be read
     */
    private static String sha256(Path file) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            for (int read; (read = stream.read(buffer)) > 0; ) sha.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    /**
     * Delete a folder and everything below it; missing folders are ignored.
     *
     * @param root folder to delete
     * @throws IOException if a file cannot be deleted
     */
    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            // Delete children before their parent folder.
            for (Path path : walk.sorted(Collections.reverseOrder()).toList()) Files.delete(path);
        }
    }

    /**
     * Median of a list of values.
     *
     * @param values measurements (may be empty)
     * @return the median, or NaN for an empty list
     */
    static double median(List<Double> values) {
        if (values.isEmpty()) return Double.NaN;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    /**
     * Format a number with three decimals, or an empty string for NaN.
     *
     * @param value number to format
     * @return formatted text
     */
    private static String fmt(double value) {
        return Double.isNaN(value) ? "" : String.format(Locale.ROOT, "%.3f", value);
    }
}
