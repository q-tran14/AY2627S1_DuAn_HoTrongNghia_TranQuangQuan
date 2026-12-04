package algorithms.imhui;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * IM-HUI (Incremental Mining-based High Utility Itemsets), re-implemented by the project from the
 * pseudocode of: S. R. Meruva and B. Venkateswarlu, "Dynamic Association Mining Techniques for the
 * Faster Extraction of High Utility Itemsets from Incremental Databases", Engineering, Technology &amp;
 * Applied Science Research 15(1):19396-19400, 2025 (DOI 10.48084/etasr.9295, CC BY 4.0).
 * The authors publish no source code.
 *
 * <p><b>What the paper specifies.</b> Algorithm 1 works on the dynamic transactional database DTB:
 * compute the TWU of every item, keep the items with TWU &gt;= Mutil, order them by TWU, scan DTB to
 * build the utility list of each kept item and the EUCS (TWU of every pair of items), then call
 * Construct_HUIs. Algorithm 2 (Construct_HUIs) outputs X when the sum of its iutils is at least Mutil,
 * explores the extensions of X only when sum(iutils + rutils) is at least Mutil, and builds XY only when
 * EUCS(x, y) is at least Mutil. Updates are new transactions appended to DTB by a scheduler.</p>
 *
 * <p><b>Choices made where the paper is silent</b> (documented for the report):</p>
 * <ul>
 *   <li>The DTB is kept in memory; {@link #appendBatch} reads only the new transactions and
 *       {@link #mine} re-runs Algorithm 1 on the whole in-memory DTB (the paper gives no structure
 *       carried between updates beyond the database itself).</li>
 *   <li>Items are ordered by ascending TWU, ties by identifier, as in FHM which the paper follows.</li>
 *   <li>Utility lists of k-itemsets are built with the FHM construct procedure (subtracting the
 *       prefix utility), and utilities use {@code long} with overflow checks.</li>
 *   <li>The EUCS is a dense pair matrix when at most {@link #DENSE_EUCS_LIMIT} items pass the TWU
 *       filter, otherwise a hash map.</li>
 * </ul>
 * <p>IM-HUI has no recency (reinduction) filter: its output is every itemset with utility &gt;= Mutil
 * over all transactions appended so far.</p>
 */
public final class AlgoIMHUI {
    /** Largest number of promising items for which the EUCS is stored as a dense matrix. */
    public static final int DENSE_EUCS_LIMIT = 4000;

    /** Number of HUIs written by the last {@link #mine}. */
    public long huiCount;
    /** Number of utility lists constructed (join operations) in the last {@link #mine}. */
    public long joinCount;
    /** Number of joins skipped by the EUCS check in the last {@link #mine}. */
    public long eucsPruned;
    /** Number of transactions appended since {@link #initialize}. */
    public int transactionCount;
    /** Time of the last {@link #mine}, in nanoseconds. */
    public long mineNanos;

    /** Item identifiers of every transaction appended so far (the in-memory DTB). */
    private final List<int[]> dbItems = new ArrayList<>();
    /** Item utilities of every transaction, same index as {@link #dbItems}. */
    private final List<long[]> dbUtils = new ArrayList<>();
    /** Minimum utility threshold Mutil. */
    private long minUtil;
    /** True after {@link #initialize}. */
    private boolean initialized;

    /** Utility list of an itemset: (tid, iutil, rutil) entries in increasing TID order. */
    private static final class UtilityList {
        /** Last item of the itemset (its rank in the TWU order). */
        final int rank;
        /** Transaction identifiers. */
        int[] tids = new int[4];
        /** Utility of the itemset in each transaction. */
        long[] iutils = new long[4];
        /** Remaining utility in each transaction. */
        long[] rutils = new long[4];
        /** Number of entries. */
        int size;
        /** Sum of iutils. */
        long sumIutils;
        /** Sum of rutils. */
        long sumRutils;

        /**
         * Create an empty list for an itemset ending with the item of the given rank.
         *
         * @param rank rank of the last item in the TWU order
         */
        UtilityList(int rank) {
            this.rank = rank;
        }

        /**
         * Append one entry; TIDs must be increasing.
         *
         * @param tid   transaction identifier
         * @param iutil utility of the itemset in the transaction
         * @param rutil remaining utility in the transaction
         */
        void add(int tid, long iutil, long rutil) {
            if (size == tids.length) {
                tids = Arrays.copyOf(tids, size * 2);
                iutils = Arrays.copyOf(iutils, size * 2);
                rutils = Arrays.copyOf(rutils, size * 2);
            }
            tids[size] = tid;
            iutils[size] = iutil;
            rutils[size] = rutil;
            size++;
            sumIutils = Math.addExact(sumIutils, iutil);
            sumRutils = Math.addExact(sumRutils, rutil);
        }

        /**
         * Binary search of a transaction.
         *
         * @param tid transaction identifier
         * @return index of the entry, or -1 if the itemset does not occur in that transaction
         */
        int indexOf(int tid) {
            int index = Arrays.binarySearch(tids, 0, size, tid);
            return index >= 0 ? index : -1;
        }
    }

    /** Ranked identifiers of the promising items of the current mine (rank → item id). */
    private int[] itemOfRank;
    /** Dense EUCS (rank × rank, upper triangle used), or null when the map is used. */
    private long[] eucsDense;
    /** Sparse EUCS keyed by {@code rankA * n + rankB} with rankA &lt; rankB, or null. */
    private Map<Long, Long> eucsSparse;
    /** Number of promising items of the current mine. */
    private int promising;
    /** Output of the current mine. */
    private BufferedWriter writer;
    /** Item ranks of the current prefix. */
    private int[] prefix;

    /**
     * Start a new session with an empty database.
     *
     * @param minUtility minimum utility threshold Mutil, positive
     */
    public void initialize(long minUtility) {
        if (minUtility <= 0) throw new IllegalArgumentException("minUtility must be positive");
        minUtil = minUtility;
        dbItems.clear();
        dbUtils.clear();
        transactionCount = 0;
        huiCount = joinCount = eucsPruned = mineNanos = 0;
        initialized = true;
    }

    /**
     * Append the transactions of a new batch file (SPMF format) to the in-memory database.
     * The whole batch is validated before it is added.
     *
     * @param input batch file holding only new transactions
     * @return number of transactions added
     * @throws IOException if the file cannot be read or holds invalid data
     */
    public int appendBatch(String input) throws IOException {
        if (!initialized) throw new IllegalStateException("Call initialize first");
        List<int[]> newItems = new ArrayList<>();
        List<long[]> newUtils = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(Path.of(input), StandardCharsets.UTF_8)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (line.isEmpty() || "#%@".indexOf(line.charAt(0)) >= 0) continue;
                try {
                    // Parse items : TU : utilities and check that TU is their sum.
                    String[] fields = line.split(":", -1);
                    if (fields.length != 3) throw new IllegalArgumentException("Expected three fields");
                    String[] ids = fields[0].trim().split("\\s+"), values = fields[2].trim().split("\\s+");
                    if (ids.length != values.length) throw new IllegalArgumentException("Item/utility count mismatch");
                    int[] items = new int[ids.length];
                    long[] utils = new long[ids.length];
                    long sum = 0;
                    for (int i = 0; i < ids.length; i++) {
                        items[i] = Integer.parseInt(ids[i]);
                        utils[i] = Long.parseLong(values[i]);
                        if (items[i] <= 0 || utils[i] < 0) throw new IllegalArgumentException("Invalid item or utility");
                        sum = Math.addExact(sum, utils[i]);
                    }
                    if (sum != Long.parseLong(fields[1].trim())) throw new IllegalArgumentException("TU differs from sum");
                    newItems.add(items);
                    newUtils.add(utils);
                } catch (IllegalArgumentException | ArithmeticException e) {
                    throw new IOException("Invalid data at line " + lineNumber + ": " + e.getMessage(), e);
                }
            }
        }
        dbItems.addAll(newItems);
        dbUtils.addAll(newUtils);
        transactionCount += newItems.size();
        return newItems.size();
    }

    /**
     * Algorithm 1 of the paper on the whole in-memory database, writing every HUI to the output.
     *
     * @param output file that receives the HUIs ({@code items #UTIL: u} per line)
     * @throws IOException if the output cannot be written
     */
    public void mine(String output) throws IOException {
        if (!initialized) throw new IllegalStateException("Call initialize first");
        long start = System.nanoTime();
        huiCount = joinCount = eucsPruned = 0;

        // Step 1: TWU of every single item over DTB.
        Map<Integer, Long> twu = new HashMap<>();
        for (int t = 0; t < dbItems.size(); t++) {
            long tu = 0;
            for (long u : dbUtils.get(t)) tu = Math.addExact(tu, u);
            for (int item : dbItems.get(t)) twu.merge(item, tu, Math::addExact);
        }
        // Step 2: keep items with TWU >= Mutil (Inew) and order them by ascending TWU.
        List<Integer> kept = new ArrayList<>();
        for (Map.Entry<Integer, Long> e : twu.entrySet()) if (e.getValue() >= minUtil) kept.add(e.getKey());
        kept.sort((a, b) -> {
            int c = Long.compare(twu.get(a), twu.get(b));
            return c != 0 ? c : Integer.compare(a, b);
        });
        promising = kept.size();
        itemOfRank = new int[promising];
        Map<Integer, Integer> rankOf = new HashMap<>();
        for (int r = 0; r < promising; r++) {
            itemOfRank[r] = kept.get(r);
            rankOf.put(kept.get(r), r);
        }

        // Step 3: scan DTB once more: revised transactions (promising items in rank order) give the
        // utility lists of single items and the EUCS.
        UtilityList[] singles = new UtilityList[promising];
        for (int r = 0; r < promising; r++) singles[r] = new UtilityList(r);
        boolean dense = promising <= DENSE_EUCS_LIMIT;
        eucsDense = dense ? new long[promising * promising] : null;
        eucsSparse = dense ? null : new HashMap<>();
        for (int t = 0; t < dbItems.size(); t++) {
            int[] items = dbItems.get(t);
            long[] utils = dbUtils.get(t);
            // Revised transaction: (rank, utility) of the promising items, sorted by rank.
            int m = 0;
            long[] packed = new long[items.length];
            long revisedTu = 0;
            for (int i = 0; i < items.length; i++) {
                Integer r = rankOf.get(items[i]);
                if (r == null) continue;
                packed[m++] = ((long) r << 32) | i;
                revisedTu = Math.addExact(revisedTu, utils[i]);
            }
            Arrays.sort(packed, 0, m);
            // Utility lists: rutil = utility of the items after this one in the revised transaction.
            long remaining = revisedTu;
            for (int k = 0; k < m; k++) {
                int r = (int) (packed[k] >>> 32);
                long u = utils[(int) packed[k]];
                remaining -= u;
                singles[r].add(t + 1, u, remaining);
            }
            // EUCS: TWU (here the revised TU, as in FHM) of every pair of promising items.
            for (int a = 0; a < m; a++) {
                int ra = (int) (packed[a] >>> 32);
                for (int b = a + 1; b < m; b++) {
                    int rb = (int) (packed[b] >>> 32);
                    if (dense) eucsDense[ra * promising + rb] = Math.addExact(eucsDense[ra * promising + rb], revisedTu);
                    else eucsSparse.merge((long) ra * promising + rb, revisedTu, Math::addExact);
                }
            }
        }

        // Step 4: Construct_HUIs(empty prefix, single-item lists).
        Path out = Path.of(output).toAbsolutePath().normalize();
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        prefix = new int[Math.max(1, promising)];
        try (BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            writer = w;
            constructHUIs(null, Arrays.asList(singles), 0);
        } finally {
            writer = null;
            mineNanos = System.nanoTime() - start;
        }
    }

    /**
     * Algorithm 2 (Construct_HUIs): output and extend each itemset of the list.
     *
     * @param p      utility list of the common prefix, or null for the empty prefix
     * @param lists  utility lists of the extensions of the prefix by one item, in rank order
     * @param depth  number of items in the prefix
     * @throws IOException if the output cannot be written or the thread is interrupted
     */
    private void constructHUIs(UtilityList p, List<UtilityList> lists, int depth) throws IOException {
        for (int i = 0; i < lists.size(); i++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Mining interrupted");
            UtilityList x = lists.get(i);
            prefix[depth] = x.rank;
            // Output X when sum(iutils) >= Mutil.
            if (x.sumIutils >= minUtil) write(depth + 1, x.sumIutils);
            // Explore extensions only when sum(iutils + rutils) >= Mutil.
            if (Math.addExact(x.sumIutils, x.sumRutils) >= minUtil) {
                List<UtilityList> extensions = new ArrayList<>();
                for (int j = i + 1; j < lists.size(); j++) {
                    UtilityList y = lists.get(j);
                    // EUCS check on the last items of X and Y.
                    if (eucs(x.rank, y.rank) < minUtil) {
                        eucsPruned++;
                        continue;
                    }
                    UtilityList xy = construct(p, x, y);
                    joinCount++;
                    if (xy.size > 0) extensions.add(xy);
                }
                constructHUIs(x, extensions, depth + 1);
            }
        }
    }

    /**
     * EUCS value of a pair of ranks.
     *
     * @param a rank of the first item (smaller)
     * @param b rank of the second item (larger)
     * @return TWU of the pair (0 if they never co-occur)
     */
    private long eucs(int a, int b) {
        if (eucsDense != null) return eucsDense[a * promising + b];
        Long v = eucsSparse.get((long) a * promising + b);
        return v == null ? 0 : v;
    }

    /**
     * FHM construct procedure: utility list of P ∪ x ∪ y from those of P ∪ x and P ∪ y.
     *
     * @param p utility list of P, or null for the empty prefix
     * @param x utility list of P ∪ x
     * @param y utility list of P ∪ y
     * @return utility list of P ∪ x ∪ y
     */
    private static UtilityList construct(UtilityList p, UtilityList x, UtilityList y) {
        UtilityList xy = new UtilityList(y.rank);
        for (int k = 0; k < x.size; k++) {
            int tid = x.tids[k];
            int ky = y.indexOf(tid);
            if (ky < 0) continue;
            long util = Math.addExact(x.iutils[k], y.iutils[ky]);
            if (p != null) util -= p.iutils[p.indexOf(tid)];
            xy.add(tid, util, y.rutils[ky]);
        }
        return xy;
    }

    /**
     * Write the current prefix as one output line.
     *
     * @param length  number of items
     * @param utility utility of the itemset
     * @throws IOException if the output cannot be written
     */
    private void write(int length, long utility) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < length; i++) line.append(itemOfRank[prefix[i]]).append(' ');
        line.append("#UTIL: ").append(utility);
        writer.write(line.toString());
        writer.newLine();
        huiCount++;
    }

    /**
     * One-shot run on a single file.
     *
     * @param input      SPMF utility database
     * @param output     file that receives the HUIs
     * @param minUtility minimum utility threshold
     * @throws IOException if a file cannot be read or written
     */
    public void runAlgorithm(String input, String output, long minUtility) throws IOException {
        initialize(minUtility);
        appendBatch(input);
        mine(output);
    }
}
