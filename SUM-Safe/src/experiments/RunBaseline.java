package experiments;

import algorithms.imhui.AlgoIMHUI;
import algorithms.msum.AlgoMSUM;
import algorithms.sum.AlgoSUMSafe;
import algorithms.sum.AlgoSUMSafeMap;
import ca.pfv.spmf.algorithms.frequentpatterns.efim.AlgoEFIM;
import ca.pfv.spmf.algorithms.frequentpatterns.efim.AlgoIMEFIM;
import ca.pfv.spmf.algorithms.frequentpatterns.fhmds.ds.AlgoFHM_DS;
import ca.pfv.spmf.algorithms.frequentpatterns.fhmds.naive.AlgoFHMDS_Naive;
import ca.pfv.spmf.algorithms.frequentpatterns.hui_miner.AlgoEIHI;
import ca.pfv.spmf.algorithms.frequentpatterns.hui_miner.AlgoFHM;
import ca.pfv.spmf.algorithms.frequentpatterns.hui_miner.AlgoFHM_Freq;
import ca.pfv.spmf.algorithms.frequentpatterns.hui_miner.AlgoHUIMiner;
import ca.pfv.spmf.algorithms.frequentpatterns.hui_miner.AlgoHUI_LIST_INS;
import ca.pfv.spmf.algorithms.frequentpatterns.rminer_sminer.AlgoScentedUtilityMiner;
import ca.pfv.spmf.algorithms.frequentpatterns.ulbminer.AlgoULBMiner;
import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import tools.PeakHeapSampler;

/**
 * Experiment client that runs ONE algorithm configuration inside the current JVM.
 *
 * <p>The client only calls the server classes (SUM-Safe, the official SUM source and the
 * unmodified SPMF baselines in vendor/spmf); no baseline source is changed. Every algorithm
 * is measured by the same protocol: wall-clock time around the server call(s), a sampled
 * peak of used heap ({@link PeakHeapSampler}) and the HUI set read back from its output file.</p>
 *
 * <p>Usage: {@code RunBaseline algorithm input outputDir minUtility [key=value ...]}.
 * Options: {@code batches=N} (number of insertion updates, default 1),
 * {@code maxR=N} (reinduction window W of sum-safe, sum-original and m-sum; default
 * {@value Integer#MAX_VALUE} = no recency filter),
 * {@code pruning=true|false}, {@code relevance=true|false} and {@code policy=fixed|paper} (SUM-Safe),
 * {@code minsupp=F} (fhm-freq, fraction in (0,1]), {@code k=N window=N batchSize=N} (fhmds, fhmds-naive),
 * {@code sampleMs=N} (memory sampling period, default 5).</p>
 *
 * <p>With {@code batches=N>1} the input is split, by line order, into N consecutive parts.
 * EIHI and HUI-LIST-INS receive the line ranges of each update on the same object; SUM-Safe
 * receives each part through {@code appendBatch}; every other algorithm (static ones, the official
 * SUM source, m-SUM, FHM-Freq and FHMDS) is re-run from scratch on each cumulative prefix.
 * Preparing the batch/prefix files is not included in the time. Time, peak heap and HUI count are
 * reported per update ({@code update_ms}, {@code update_peak_mb}, {@code update_hui}).</p>
 *
 * <p>The last output line is a machine-readable record starting with {@code RESULT}.</p>
 */
public final class RunBaseline {
    /** Every algorithm name accepted by this client, in the order shown by the help text. */
    public static final List<String> ALGORITHMS = List.of(
            "sum-safe", "sum-safe-map", "sum-original", "m-sum", "im-hui", "ulb-miner", "hui-miner", "fhm", "efim", "imefim",
            "eihi", "hui-list-ins", "fhm-freq", "fhmds", "fhmds-naive");

    /** Algorithms that apply the reinduction counter with window {@code maxR}. */
    private static final Set<String> REINDUCTION = Set.of("sum-safe", "sum-safe-map", "sum-original", "m-sum");

    /**
     * Algorithms whose output, under the default options, is the complete set of itemsets with
     * utility at least minUtility over the cumulative database. Their HUI digests are expected to
     * coincide. sum-original is excluded because the audit shows it can omit HUIs; fhm-freq adds a
     * support constraint; fhmds variants return top-k per sliding window.
     */
    public static final Set<String> EXACT_TASK = Set.of(
            "sum-safe", "sum-safe-map", "im-hui", "ulb-miner", "hui-miner", "fhm", "efim", "imefim", "eihi", "hui-list-ins");

    /** Algorithms that keep their own state across updates and accept line ranges or batches. */
    private static final Set<String> INCREMENTAL = Set.of("sum-safe", "sum-safe-map", "im-hui", "eihi", "hui-list-ins");

    /** Option names accepted after the four positional arguments. */
    private static final Set<String> OPTION_NAMES = Set.of(
            "batches", "maxR", "pruning", "relevance", "policy", "minsupp", "k", "window", "batchSize", "sampleMs", "updateTimeout", "order", "search", "twu");

    /** Exit code used when one update exceeds {@code updateTimeout}. */
    public static final int TIMEOUT_EXIT = 3;

    /** Utility class; not instantiated. */
    private RunBaseline() {
    }

    /**
     * Run one configuration and print a {@code RESULT} line.
     *
     * @param args algorithm, input file, output directory, minUtility, then optional key=value pairs
     * @throws Exception if the arguments are invalid or the algorithm fails
     */
    public static void main(String[] args) throws Exception {
        // Step 1: parse positional arguments and options.
        if (args.length < 4)
            throw new IllegalArgumentException("baseline algorithm input outputDir minUtility [key=value ...]");
        String algorithm = args[0].toLowerCase(Locale.ROOT);
        if (!ALGORITHMS.contains(algorithm))
            throw new IllegalArgumentException("Unknown algorithm " + algorithm + "; choose " + ALGORITHMS);
        Path input = Path.of(args[1]).toAbsolutePath().normalize();
        Path outputDir = Path.of(args[2]).toAbsolutePath().normalize();
        long minUtility = Long.parseLong(args[3]);
        Map<String, String> options = parseOptions(Arrays.copyOfRange(args, 4, args.length));
        int batches = Integer.parseInt(options.getOrDefault("batches", "1"));
        long sampleMs = Long.parseLong(options.getOrDefault("sampleMs", "5"));
        long updateTimeoutMs = Long.parseLong(options.getOrDefault("updateTimeout", "0")) * 1000;

        // Step 2: validate the configuration before any work is done.
        if (!Files.isRegularFile(input)) throw new IllegalArgumentException("Input not found: " + input);
        if (minUtility <= 0) throw new IllegalArgumentException("minUtility must be positive");
        if (minUtility > Integer.MAX_VALUE && !algorithm.startsWith("sum"))
            throw new IllegalArgumentException("SPMF baselines take an int threshold; minUtility too large");
        if (batches < 1) throw new IllegalArgumentException("batches must be >= 1");
        Files.createDirectories(outputDir);

        // Step 3: read the transaction lines once and compute the batch boundaries.
        List<String> lines = Files.readAllLines(input, StandardCharsets.UTF_8);
        if (batches > 1) requirePlainTransactions(lines);
        int[] bounds = boundaries(lines.size(), batches);

        // Step 4: write the files needed by the chosen update mode (not timed).
        List<Path> parts = new ArrayList<>();
        if (batches > 1 && (algorithm.startsWith("sum-safe") || algorithm.equals("im-hui"))) {
            // SUM-Safe reads ONLY the new transactions of each update.
            for (int b = 0; b < batches; b++) parts.add(writeLines(outputDir.resolve(name("batch", b)), lines, bounds[b], bounds[b + 1]));
        } else if (batches > 1 && !INCREMENTAL.contains(algorithm)) {
            // Static algorithms are re-run on the whole cumulative prefix after each update.
            for (int b = 0; b < batches; b++) parts.add(writeLines(outputDir.resolve(name("prefix", b)), lines, 0, bounds[b + 1]));
        } else {
            // Single run, or EIHI / HUI-LIST-INS that read line ranges of the original file.
            for (int b = 0; b < batches; b++) parts.add(input);
        }

        // Step 5: run every update under one memory sampler and record per-update times.
        double[] updateMillis = new double[batches];
        double[] updatePeakMb = new double[batches];
        int[] updateHui = new int[batches];
        Path finalOutput = outputDir.resolve(name("output", batches - 1));
        double peakMb = 0;
        System.gc();
        try (PeakHeapSampler sampler = new PeakHeapSampler(sampleMs)) {
            Object state = null;
            for (int b = 0; b < batches; b++) {
                Path output = outputDir.resolve(name("output", b));
                // Each update gets its own memory peak; the overall peak is their maximum.
                sampler.reset();
                Thread watchdog = startWatchdog(updateTimeoutMs, b, bounds[b + 1]);
                long start = System.nanoTime();
                state = runUpdate(algorithm, state, parts.get(b), output, minUtility, options, bounds[b], bounds[b + 1]);
                updateMillis[b] = (System.nanoTime() - start) / 1e6;
                if (watchdog != null) watchdog.interrupt();
                sampler.sample();
                updatePeakMb[b] = sampler.peakMegabytes();
                peakMb = Math.max(peakMb, updatePeakMb[b]);
                // Count this update's HUIs (not timed); intermediate files are removed to save disk.
                updateHui[b] = countPatterns(output);
                if (b < batches - 1) Files.deleteIfExists(output);
                // Report the finished update at once, so that it survives a later timeout or crash.
                System.out.printf(Locale.ROOT, "UPDATE index=%d transactions=%d status=OK ms=%.3f peak_mb=%.3f hui=%d%n",
                        b + 1, bounds[b + 1], updateMillis[b], updatePeakMb[b], updateHui[b]);
                System.out.flush();
            }
        }

        // Step 6: read back the final HUI snapshot and summarize it.
        List<String> canonical = canonicalOutput(finalOutput);
        long maxR = Long.parseLong(options.getOrDefault("maxR", String.valueOf(Integer.MAX_VALUE)));
        String relevanceOption = options.getOrDefault("relevance", "true");
        if (!relevanceOption.equals("true") && !relevanceOption.equals("false"))
            throw new IllegalArgumentException("relevance must be true or false");
        boolean relevance = Boolean.parseBoolean(relevanceOption);
        boolean recency = REINDUCTION.contains(algorithm) && relevance && maxR < lines.size();
        boolean comparable = EXACT_TASK.contains(algorithm)
                && !(algorithm.startsWith("sum-safe") && options.getOrDefault("policy", "fixed").equals("paper"))
                && !(algorithm.startsWith("sum-safe") && recency);
        // task names the output definition: equal task => equal HUI set expected (except known-faulty sum-original).
        String task = algorithm.startsWith("fhm") && !algorithm.equals("fhm") ? algorithm
                : options.getOrDefault("policy", "fixed").equals("paper") && algorithm.startsWith("sum-safe") ? "dynamic-threshold"
                : recency ? "active-items-W" + maxR
                : "all-HUI";
        double total = Arrays.stream(updateMillis).sum();

        // Step 7: print one RESULT record that BenchmarkBaselines (or a human) can parse.
        System.out.printf(Locale.ROOT,
                "RESULT algorithm=%s status=OK hui=%d digest=%s comparable=%s task=%s total_ms=%.3f update_ms=%s update_peak_mb=%s update_hui=%s peak_heap_mb=%.3f transactions=%d batches=%d min_utility=%d output=%s%n",
                algorithm, canonical.size(), digest(canonical), comparable, task, total, join(updateMillis),
                join(updatePeakMb), Arrays.stream(updateHui).mapToObj(Integer::toString).reduce((a, c) -> a + ";" + c).orElse(""),
                peakMb, lines.size(), batches, minUtility, finalOutput);
    }

    /**
     * Execute one update of the selected algorithm.
     *
     * @param algorithm  algorithm name from {@link #ALGORITHMS}
     * @param state      object kept from the previous update (incremental algorithms), or null
     * @param input      file to read in this update (batch, prefix or original file)
     * @param output     file that receives this update's HUI snapshot
     * @param minUtility absolute minimum utility threshold
     * @param options    parsed key=value options
     * @param firstLine  index of the first line of this update in the original input (inclusive)
     * @param lastLine   index after the last line of this update in the original input (exclusive)
     * @return the object to pass to the next update (the same instance for incremental algorithms)
     * @throws Exception if the server class fails
     */
    private static Object runUpdate(String algorithm, Object state, Path input, Path output, long minUtility,
                                    Map<String, String> options, int firstLine, int lastLine) throws Exception {
        String in = input.toString();
        String out = output.toString();
        int minInt = (int) Math.min(minUtility, Integer.MAX_VALUE);
        int maxR = Integer.parseInt(options.getOrDefault("maxR", String.valueOf(Integer.MAX_VALUE)));
        switch (algorithm) {
            case "sum-safe": {
                // SUM-Safe keeps histories in one object; each call appends only the new batch.
                AlgoSUMSafe miner = (AlgoSUMSafe) state;
                if (miner == null) {
                    miner = new AlgoSUMSafe();
                    AlgoSUMSafe.ThresholdPolicy policy = options.getOrDefault("policy", "fixed").equals("paper")
                            ? AlgoSUMSafe.ThresholdPolicy.PAPER_MIN_ALL_SINGLETONS : AlgoSUMSafe.ThresholdPolicy.FIXED;
                    // Enumeration order: twu (default), id (midterm version) or utility (SPMF SUM order).
                    miner.setItemOrder(switch (options.getOrDefault("order", "twu")) {
                        case "twu" -> AlgoSUMSafe.ItemOrder.TWU_ASC;
                        case "id" -> AlgoSUMSafe.ItemOrder.ID;
                        case "utility" -> AlgoSUMSafe.ItemOrder.UTILITY_ASC;
                        default -> throw new IllegalArgumentException("order must be twu, id or utility");
                    });
                    // Component switches for the ablation study: dfs|bfs and TWU filter on/off.
                    miner.setSearchStrategy(switch (options.getOrDefault("search", "dfs")) {
                        case "dfs" -> AlgoSUMSafe.SearchStrategy.DFS;
                        case "bfs" -> AlgoSUMSafe.SearchStrategy.BFS;
                        default -> throw new IllegalArgumentException("search must be dfs or bfs");
                    });
                    miner.setTwuFilter(Boolean.parseBoolean(options.getOrDefault("twu", "true")));
                    miner.setRelevanceFilter(Boolean.parseBoolean(options.getOrDefault("relevance", "true")));
                    miner.initialize(minUtility, maxR, Boolean.parseBoolean(options.getOrDefault("pruning", "true")), policy);
                }
                miner.appendBatch(in);
                miner.mine(out);
                // Search statistics, printed for the component study.
                System.out.printf(Locale.ROOT, "STATS joins=%d nodes=%d pruned=%d active=%d%n",
                        miner.joinAttempts, miner.visitedNodes, miner.prunedBranches, miner.activeItemCount);
                return miner;
            }
            case "im-hui": {
                // IM-HUI (ETASR 2025), project re-implementation: in-memory DTB, re-mined after each update.
                AlgoIMHUI miner = (AlgoIMHUI) state;
                if (miner == null) {
                    miner = new AlgoIMHUI();
                    miner.initialize(minUtility);
                }
                miner.appendBatch(in);
                miner.mine(out);
                System.out.printf(Locale.ROOT, "STATS joins=%d eucsPruned=%d%n", miner.joinCount, miner.eucsPruned);
                return miner;
            }
            case "sum-safe-map": {
                // Midterm SUM-Safe (HashMap + BitSet, ID order), kept for the data-structure ablation.
                AlgoSUMSafeMap miner = (AlgoSUMSafeMap) state;
                if (miner == null) {
                    miner = new AlgoSUMSafeMap();
                    AlgoSUMSafeMap.ThresholdPolicy policy = options.getOrDefault("policy", "fixed").equals("paper")
                            ? AlgoSUMSafeMap.ThresholdPolicy.PAPER_MIN_ALL_SINGLETONS : AlgoSUMSafeMap.ThresholdPolicy.FIXED;
                    miner.setRelevanceFilter(Boolean.parseBoolean(options.getOrDefault("relevance", "true")));
                    miner.initialize(minUtility, maxR, Boolean.parseBoolean(options.getOrDefault("pruning", "true")), policy);
                }
                miner.appendBatch(in);
                miner.mine(out);
                return miner;
            }
            case "sum-original": {
                // Official SPMF SUM, unmodified; endTimestamp stays 0 if it aborted internally.
                AlgoScentedUtilityMiner miner = new AlgoScentedUtilityMiner();
                miner.runAlgorithm(in, out, minUtility, maxR);
                if (miner.endTimestamp == 0) throw new IllegalStateException("Official SUM did not complete");
                return null;
            }
            case "m-sum":
                // ULB-Miner preceded by the reinduction counter (project reconstruction of m-SUM).
                new AlgoMSUM().runAlgorithm(in, out, minInt, maxR);
                return null;
            case "ulb-miner":
                new AlgoULBMiner().runAlgorithm(in, out, minInt);
                return null;
            case "hui-miner":
                new AlgoHUIMiner().runAlgorithm(in, out, minInt);
                return null;
            case "fhm":
                new AlgoFHM().runAlgorithm(in, out, minInt);
                return null;
            case "efim":
                // Transaction merging and subtree-utility pruning ON, no transaction limit: SPMF defaults.
                new AlgoEFIM().runAlgorithm(minInt, in, out, true, Integer.MAX_VALUE, true);
                return null;
            case "imefim":
                new AlgoIMEFIM().runAlgorithm(minInt, in, out, true, Integer.MAX_VALUE, true);
                return null;
            case "fhm-freq": {
                // HUIs that ALSO satisfy a relative minimum support (paper Sect. 6.2 baseline).
                double minsupp = Double.parseDouble(require(options, "minsupp", algorithm));
                new AlgoFHM_Freq().runAlgorithm(in, out, minInt, minsupp);
                return null;
            }
            case "eihi": {
                // EIHI updates its trie with the new line range; then all HUIs so far are written.
                AlgoEIHI miner = state == null ? new AlgoEIHI() : (AlgoEIHI) state;
                miner.runAlgorithm(in, minInt, firstLine, lastLine);
                miner.writeHUIsToFile(out);
                return miner;
            }
            case "hui-list-ins": {
                // HUI-LIST-INS writes the HUIs of the cumulative database to the given file.
                AlgoHUI_LIST_INS miner = state == null ? new AlgoHUI_LIST_INS() : (AlgoHUI_LIST_INS) state;
                miner.runAlgorithm(in, out, minInt, firstLine, lastLine);
                miner.closeFile();
                return miner;
            }
            case "fhmds":
                new AlgoFHM_DS().runAlgorithm(in, intOption(options, "k", algorithm),
                        intOption(options, "window", algorithm), intOption(options, "batchSize", algorithm), out);
                return null;
            case "fhmds-naive":
                new AlgoFHMDS_Naive().runAlgorithm(in, intOption(options, "k", algorithm),
                        intOption(options, "window", algorithm), intOption(options, "batchSize", algorithm), out);
                return null;
            default:
                throw new IllegalArgumentException("Unknown algorithm " + algorithm);
        }
    }

    /**
     * Start a daemon thread that ends the JVM if one update runs longer than the deadline.
     * The thread prints an {@code UPDATE ... status=TIMEOUT} line first, so the caller can record
     * which update hit the deadline while keeping the updates that finished before it.
     *
     * @param timeoutMs    deadline of one update in milliseconds; 0 disables the watchdog
     * @param index        zero-based update index
     * @param transactions cumulative number of transactions after this update
     * @return the started thread (interrupt it when the update finishes), or null if disabled
     */
    private static Thread startWatchdog(long timeoutMs, int index, int transactions) {
        if (timeoutMs <= 0) return null;
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(timeoutMs);
            } catch (InterruptedException finished) {
                return; // the update ended in time
            }
            System.out.printf(Locale.ROOT, "UPDATE index=%d transactions=%d status=TIMEOUT%n", index + 1, transactions);
            System.out.flush();
            Runtime.getRuntime().halt(TIMEOUT_EXIT);
        }, "update-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        return watchdog;
    }

    /**
     * Parse {@code key=value} options and reject unknown keys.
     *
     * @param args option tokens
     * @return options in the order given
     */
    static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (String token : args) {
            // Each token must have the form key=value with a known key.
            int split = token.indexOf('=');
            if (split <= 0 || split == token.length() - 1)
                throw new IllegalArgumentException("Option must be key=value: " + token);
            String key = token.substring(0, split);
            if (!OPTION_NAMES.contains(key)) throw new IllegalArgumentException("Unknown option: " + key);
            options.put(key, token.substring(split + 1));
        }
        return options;
    }

    /**
     * Return a mandatory option or fail with a message naming the algorithm.
     *
     * @param options   parsed options
     * @param key       option name
     * @param algorithm algorithm that needs the option
     * @return the option value
     */
    private static String require(Map<String, String> options, String key, String algorithm) {
        String value = options.get(key);
        if (value == null) throw new IllegalArgumentException(algorithm + " requires " + key + "=...");
        return value;
    }

    /**
     * Return a mandatory positive integer option.
     *
     * @param options   parsed options
     * @param key       option name
     * @param algorithm algorithm that needs the option
     * @return the positive integer value
     */
    private static int intOption(Map<String, String> options, String key, String algorithm) {
        int value = Integer.parseInt(require(options, key, algorithm));
        if (value <= 0) throw new IllegalArgumentException(key + " must be positive");
        return value;
    }

    /**
     * Reject blank and metadata lines, because EIHI and HUI-LIST-INS skip them without
     * advancing their line counter, which would shift the update boundaries.
     *
     * @param lines all lines of the input file
     */
    private static void requirePlainTransactions(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isEmpty() || "#%@".indexOf(line.charAt(0)) >= 0)
                throw new IllegalArgumentException("batches>1 needs one transaction per line; line " + (i + 1) + " is blank/metadata");
        }
    }

    /**
     * Split {@code count} lines into {@code batches} consecutive, nearly equal ranges.
     *
     * @param count   number of lines
     * @param batches number of updates
     * @return array of length batches+1; update b covers lines [result[b], result[b+1])
     */
    static int[] boundaries(int count, int batches) {
        int[] bounds = new int[batches + 1];
        // Use long arithmetic so that count*b cannot overflow.
        for (int b = 0; b <= batches; b++) bounds[b] = (int) ((long) count * b / batches);
        return bounds;
    }

    /**
     * Build a file name such as {@code batch-01.txt}.
     *
     * @param prefix name prefix
     * @param index  zero-based update index
     * @return file name with a one-based, two-digit number
     */
    private static String name(String prefix, int index) {
        return String.format(Locale.ROOT, "%s-%02d.txt", prefix, index + 1);
    }

    /**
     * Write a range of lines to a file.
     *
     * @param target destination file
     * @param lines  source lines
     * @param from   first index (inclusive)
     * @param to     last index (exclusive)
     * @return the destination path
     * @throws IOException if the file cannot be written
     */
    private static Path writeLines(Path target, List<String> lines, int from, int to) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            for (int i = from; i < to; i++) {
                writer.write(lines.get(i));
                writer.newLine();
            }
        }
        return target;
    }

    /**
     * Read an SPMF-style output file and return one canonical line per pattern.
     * Items are sorted numerically so that algorithms using different item orders compare equal;
     * metadata lines ({@code @...}) and any text after the utility value (e.g. {@code #SUP:}) are ignored.
     *
     * @param output output file written by an algorithm
     * @return sorted list of {@code "i1 i2 ...:utility"} strings
     * @throws IOException if the file cannot be read
     */
    static List<String> canonicalOutput(Path output) throws IOException {
        List<String> result = new ArrayList<>();
        if (!Files.exists(output)) return result;
        try (var reader = Files.newBufferedReader(output, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                // Skip blank and metadata lines.
                int marker = line.indexOf("#UTIL:");
                if (line.isBlank() || line.startsWith("@") || marker < 0) continue;
                // Parse and sort the item identifiers.
                String itemsPart = line.substring(0, marker).trim();
                int[] items = itemsPart.isEmpty() ? new int[0]
                        : Arrays.stream(itemsPart.split("\\s+")).mapToInt(Integer::parseInt).sorted().toArray();
                // Keep only the first token after #UTIL: as the utility value; FHMDS prints it as a
                // decimal ("31.0"), so normalize numerically to make "31" and "31.0" identical.
                String utility = line.substring(marker + 6).trim().split("\\s+")[0];
                String normalized = new BigDecimal(utility).stripTrailingZeros().toPlainString();
                StringJoiner joiner = new StringJoiner(" ");
                for (int item : items) joiner.add(Integer.toString(item));
                result.add(joiner + ":" + normalized);
            }
        }
        result.sort(null);
        return result;
    }

    /**
     * Count the pattern lines ({@code ... #UTIL: ...}) of an output file without keeping them.
     *
     * @param output output file (may be missing, which counts as zero patterns)
     * @return number of pattern lines
     * @throws IOException if the file cannot be read
     */
    private static int countPatterns(Path output) throws IOException {
        if (!Files.exists(output)) return 0;
        int count = 0;
        try (var reader = Files.newBufferedReader(output, StandardCharsets.UTF_8)) {
            for (String line; (line = reader.readLine()) != null; )
                if (!line.startsWith("@") && line.contains("#UTIL:")) count++;
        }
        return count;
    }

    /**
     * Join numbers with ';' using three decimals.
     *
     * @param values numbers to join
     * @return text such as {@code 1.000;2.500}
     */
    private static String join(double[] values) {
        StringJoiner joiner = new StringJoiner(";");
        for (double value : values) joiner.add(String.format(Locale.ROOT, "%.3f", value));
        return joiner.toString();
    }

    /**
     * Compute a short SHA-256 fingerprint of a canonical HUI list.
     *
     * @param canonical sorted canonical lines
     * @return first 16 hexadecimal characters of the SHA-256 digest
     * @throws NoSuchAlgorithmException if SHA-256 is unavailable (never on a standard JDK)
     */
    static String digest(List<String> canonical) throws NoSuchAlgorithmException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        for (String line : canonical) {
            sha.update(line.getBytes(StandardCharsets.UTF_8));
            sha.update((byte) '\n');
        }
        return HexFormat.of().formatHex(sha.digest()).substring(0, 16);
    }
}
