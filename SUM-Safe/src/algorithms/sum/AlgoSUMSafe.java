package algorithms.sum;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;

/**
 * SUM-Safe: a corrected, incremental miner for high-utility itemsets (HUIs) with the reinduction
 * counter of SUM (Sra &amp; Chand, 2024).
 *
 * <p><b>Task.</b> After the batches appended so far, output every itemset X whose items are all
 * active ({@code RC(i) = maxR - (N - lastTid(i)) >= 0}) and whose utility over the whole history is at
 * least the current threshold, with its exact utility. Utilities must be nonnegative.</p>
 *
 * <p><b>Data structures.</b> For every item the history keeps sorted parallel arrays (TID, utility).
 * Mining builds, for each active item, a vertical list (TID, utility, remaining utility) and joins
 * lists by a linear merge of sorted TID arrays. No boxed values are used on the mining path. The
 * midterm version with {@code HashMap<TID, Long>} and {@code BitSet} is kept as {@link AlgoSUMSafeMap}.</p>
 *
 * <p><b>Search.</b> Depth-first search over one fixed total order of the active items, so every
 * itemset has exactly one generation path. The order is a configurable component
 * ({@link ItemOrder}); ascending TWU is the default. A branch is pruned only when its
 * remaining-utility upper bound {@code UB(X) = sum over T containing X of (u(X,T) + ru(X,T))} is
 * below the threshold; output (U(X) &gt;= threshold) and extension (UB(X) &gt;= threshold) are separate
 * decisions. These choices do not change the output, only the work done.</p>
 *
 * <p><b>Incremental use.</b> {@link #initialize}, then any number of {@link #appendBatch} /
 * {@link #mine} calls; each batch file holds only new transactions, earlier files are never reread.
 * {@link #runAlgorithm} is the one-shot form.</p>
 */
public final class AlgoSUMSafe {
    /** Number of HUIs written by the last {@link #mine}. */
    public long huiCount;
    /** Number of list joins attempted by the last {@link #mine}. */
    public long joinAttempts;
    /** Number of itemsets (search-tree nodes) whose list was built by the last {@link #mine}. */
    public long visitedNodes;
    /** Number of branches cut by the remaining-utility bound in the last {@link #mine}. */
    public long prunedBranches;
    /** Time of the last {@link #appendBatch}, in nanoseconds. */
    public long loadNanos;
    /** Time spent building the vertical lists in the last {@link #mine}, in nanoseconds. */
    public long prepareNanos;
    /** Time of the search and output writing in the last {@link #mine}, in nanoseconds. */
    public long mineNanos;
    /** Number of transactions appended since {@link #initialize}. */
    public int transactionCount;
    /** Number of items that were active and passed the TWU filter in the last {@link #mine}. */
    public int activeItemCount;

    /** How the threshold changes between batches. */
    public enum ThresholdPolicy {
        /** The threshold given to {@link #initialize} is used for every batch. */
        FIXED,
        /** Before each non-empty batch after the first, add the minimum total utility of all singletons seen (paper Sect. 4.3). */
        PAPER_MIN_ALL_SINGLETONS
    }

    /** Total order used to enumerate itemsets; it changes the work done, never the output. */
    public enum ItemOrder {
        /** Increasing item identifier (the midterm version). */
        ID,
        /** Increasing transaction-weighted utility, ties by identifier (the usual HUIM order). */
        TWU_ASC,
        /** Increasing total utility, ties by identifier (the order of the SPMF SUM master map). */
        UTILITY_ASC
    }

    /** How the itemset tree is traversed; it changes the work and memory, never the output. */
    public enum SearchStrategy {
        /** Depth-first: one branch at a time, only the lists of the current path are kept. */
        DFS,
        /** Breadth-first (level-wise): all lists of one itemset size are kept before the next size. */
        BFS
    }

    /**
     * Retained history of one item: its occurrences in increasing TID order and its totals.
     * Arrays grow by doubling; {@code size} entries are valid.
     */
    private static final class History {
        /** TIDs of the transactions containing the item, increasing. */
        int[] tids = new int[4];
        /** Utility of the item in the transaction at the same index. */
        long[] utils = new long[4];
        /** Number of valid entries. */
        int size;
        /** Total utility of the item over all transactions. */
        long total;
        /** Transaction-weighted utility: sum of the transaction utilities of the transactions containing the item. */
        long twu;
        /** TID of the last transaction containing the item. */
        int lastTid;

        /**
         * Append one occurrence; TIDs must arrive in increasing order.
         *
         * @param tid     transaction identifier
         * @param utility utility of the item in that transaction
         */
        void add(int tid, long utility) {
            if (size == tids.length) {
                tids = Arrays.copyOf(tids, size * 2);
                utils = Arrays.copyOf(utils, size * 2);
            }
            tids[size] = tid;
            utils[size] = utility;
            size++;
        }
    }

    /**
     * Vertical list of one itemset: the transactions containing it, its utility and its remaining
     * utility in each of them, plus the two sums used by the search.
     */
    private static final class Vertical {
        /** TIDs in increasing order. */
        final int[] tids;
        /** Utility of the itemset in each transaction. */
        final long[] utils;
        /** Remaining utility (items after the last item of the itemset) in each transaction. */
        final long[] rests;
        /** Number of valid entries. */
        int size;
        /** Utility of the itemset: sum of {@code utils}. */
        long total;
        /** Upper bound of every extension: sum of {@code utils + rests}. */
        long bound;

        /**
         * Create an empty list with room for {@code capacity} transactions.
         *
         * @param capacity maximum number of entries
         */
        Vertical(int capacity) {
            tids = new int[capacity];
            utils = new long[capacity];
            rests = new long[capacity];
        }

        /**
         * Append one transaction and update the sums with overflow checks.
         *
         * @param tid     transaction identifier (increasing across calls)
         * @param utility utility of the itemset in that transaction
         * @param rest    remaining utility in that transaction
         */
        void add(int tid, long utility, long rest) {
            tids[size] = tid;
            utils[size] = utility;
            rests[size] = rest;
            size++;
            total = Math.addExact(total, utility);
            bound = Math.addExact(bound, Math.addExact(utility, rest));
        }
    }

    /** Histories of all items ever seen, by item identifier (expired items are kept for reinduction). */
    private final Map<Integer, History> histories = new TreeMap<>();
    /** Input files appended in this session; output may not overwrite them. */
    private final Set<Path> inputs = new HashSet<>();
    /** Reinduction window. */
    private int maxR;
    /** Number of non-empty batches appended. */
    private int batchCount;
    /** Number of transactions in the last appended batch. */
    private int lastBatchSize;
    /** True after {@link #initialize}. */
    private boolean initialized;
    /** True between a non-empty append and the next mine (needed by the paper policy). */
    private boolean pendingBatch;
    /** Threshold policy of the session. */
    private ThresholdPolicy policy;
    /** Minimum singleton utility after the previous mine, added to the threshold by the paper policy. */
    private Long previousMinimum;
    /** Current minimum utility threshold. */
    private long threshold;
    /** Whether the remaining-utility bound may cut branches. */
    private boolean pruning;
    /** Enumeration order; kept across {@link #initialize} calls. */
    private ItemOrder itemOrder = ItemOrder.TWU_ASC;
    /** Traversal strategy; kept across {@link #initialize} calls. */
    private SearchStrategy search = SearchStrategy.DFS;
    /** Whether items with TWU below the threshold are removed before the search; kept across sessions. */
    private boolean twuFilter = true;
    /** Whether items outside the maxR recency window are removed before the search; kept across sessions. */
    private boolean relevanceFilter = true;

    /** Active items of the current mine, in enumeration order. */
    private int[] order;
    /** Vertical list of each active item, same index as {@link #order}. */
    private Vertical[] singletons;
    /** Item identifiers of the current prefix (search stack). */
    private int[] prefix;
    /** Output of the current mine. */
    private BufferedWriter writer;
    /** Reused buffer for one output line. */
    private final StringBuilder line = new StringBuilder();

    /**
     * Choose the enumeration order used by later mines. The default is {@link ItemOrder#TWU_ASC}.
     *
     * @param order the order; must not be null
     */
    public void setItemOrder(ItemOrder order) {
        if (order == null) throw new IllegalArgumentException("Item order must not be null");
        itemOrder = order;
    }

    /**
     * Return the enumeration order used by mines.
     *
     * @return the current item order
     */
    public ItemOrder getItemOrder() {
        return itemOrder;
    }

    /**
     * Choose the traversal strategy used by later mines. The default is {@link SearchStrategy#DFS}.
     *
     * @param strategy the strategy; must not be null
     */
    public void setSearchStrategy(SearchStrategy strategy) {
        if (strategy == null) throw new IllegalArgumentException("Search strategy must not be null");
        search = strategy;
    }

    /**
     * Return the traversal strategy used by mines.
     *
     * @return the current strategy
     */
    public SearchStrategy getSearchStrategy() {
        return search;
    }

    /**
     * Enable or disable the TWU filter (removing items whose TWU is below the threshold before the
     * search). Disabling it is only meant for the component study; the output does not change.
     *
     * @param enabled true to filter (default), false to keep every active item
     */
    public void setTwuFilter(boolean enabled) {
        twuFilter = enabled;
    }

    /**
     * Tell whether the TWU filter is enabled.
     *
     * @return true if items with TWU below the threshold are removed before the search
     */
    public boolean isTwuFilter() {
        return twuFilter;
    }

    /** Enable or disable the item-level reinduction/relevance condition. */
    public void setRelevanceFilter(boolean enabled) {
        relevanceFilter = enabled;
    }

    /** Return whether the item-level reinduction/relevance condition is enabled. */
    public boolean isRelevanceFilter() {
        return relevanceFilter;
    }

    /**
     * Start a fresh in-memory session; all earlier history is cleared (the item order is kept).
     *
     * @param minUtility          initial minimum utility threshold, positive
     * @param maxReinduction      reinduction window W, nonnegative
     * @param useRemainingUtility whether the remaining-utility bound may cut branches
     * @param thresholdPolicy     how the threshold changes between batches
     */
    public void initialize(long minUtility, int maxReinduction, boolean useRemainingUtility,
                           ThresholdPolicy thresholdPolicy) {
        if (minUtility <= 0 || maxReinduction < 0 || thresholdPolicy == null)
            throw new IllegalArgumentException("Invalid threshold, maxR or policy");
        histories.clear();
        inputs.clear();
        threshold = minUtility;
        maxR = maxReinduction;
        pruning = useRemainingUtility;
        policy = thresholdPolicy;
        previousMinimum = null;
        pendingBatch = false;
        batchCount = lastBatchSize = transactionCount = activeItemCount = 0;
        huiCount = joinAttempts = visitedNodes = prunedBranches = 0;
        loadNanos = prepareNanos = mineNanos = 0;
        order = null;
        singletons = null;
        initialized = true;
    }

    /** Fail if {@link #initialize} has not been called. */
    private void requireSession() {
        if (!initialized) throw new IllegalStateException("Call initialize before appendBatch or mine");
    }

    /**
     * Return the threshold the next mine will use.
     *
     * @return current minimum utility
     */
    public long getCurrentMinUtility() {
        requireSession();
        return threshold;
    }

    /**
     * Return the number of non-empty batches appended.
     *
     * @return batch count
     */
    public int getBatchCount() {
        return batchCount;
    }

    /**
     * Return the number of transactions in the last appended batch.
     *
     * @return size of the last batch (0 for an empty batch)
     */
    public int getLastBatchSize() {
        return lastBatchSize;
    }

    /**
     * Minimum total utility over all singletons seen, including inactive and TWU-filtered items.
     *
     * @return the minimum, or empty if no item has been seen
     */
    public OptionalLong getMinimumSingletonUtility() {
        return histories.values().stream().mapToLong(h -> h.total).min();
    }

    /**
     * Read ONLY the new batch file and add it to the history. The whole batch is validated (format,
     * positive distinct item IDs, nonnegative utilities, TU equal to the sum, no overflow) before
     * anything is committed, so a malformed batch leaves the session unchanged. Empty batches are no-ops.
     *
     * @param input batch file in SPMF format ({@code items:TU:utilities})
     * @return number of transactions added
     * @throws IOException if the file cannot be read or holds invalid data
     */
    public int appendBatch(String input) throws IOException {
        requireSession();
        long start = System.nanoTime();
        // Step 1: parse the batch into a per-item delta; TIDs continue after the history.
        Map<Integer, History> delta = new HashMap<>();
        int newCount = 0;
        Path path = Path.of(input).toAbsolutePath().normalize();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String text;
            int lineNumber = 0;
            while ((text = reader.readLine()) != null) {
                lineNumber++;
                text = text.trim();
                if (text.isEmpty() || "#%@".indexOf(text.charAt(0)) >= 0) continue;
                try {
                    String[] fields = text.split(":", -1);
                    if (fields.length != 3) throw new IllegalArgumentException("Expected three fields");
                    String[] items = fields[0].trim().split("\\s+");
                    String[] values = fields[2].trim().split("\\s+");
                    if (items.length != values.length) throw new IllegalArgumentException("Item/utility count mismatch");
                    long declared = Long.parseLong(fields[1].trim()), sum = 0;
                    int[] ids = new int[items.length];
                    long[] utils = new long[items.length];
                    for (int i = 0; i < items.length; i++) {
                        ids[i] = Integer.parseInt(items[i]);
                        utils[i] = Long.parseLong(values[i]);
                        if (ids[i] <= 0 || utils[i] < 0)
                            throw new IllegalArgumentException("Require positive IDs and nonnegative utility");
                        sum = Math.addExact(sum, utils[i]);
                    }
                    // Duplicate item IDs in one transaction are rejected.
                    int[] sorted = ids.clone();
                    Arrays.sort(sorted);
                    for (int i = 1; i < sorted.length; i++)
                        if (sorted[i] == sorted[i - 1]) throw new IllegalArgumentException("Duplicate item " + sorted[i]);
                    if (sum != declared) throw new IllegalArgumentException("TU differs from sum of utilities");
                    newCount = Math.addExact(newCount, 1);
                    int tid = Math.addExact(transactionCount, newCount);
                    for (int i = 0; i < ids.length; i++) {
                        History h = delta.computeIfAbsent(ids[i], key -> new History());
                        h.add(tid, utils[i]);
                        h.total = Math.addExact(h.total, utils[i]);
                        h.twu = Math.addExact(h.twu, sum);
                        h.lastTid = tid;
                    }
                } catch (IllegalArgumentException | ArithmeticException e) {
                    throw new IOException("Invalid data at line " + lineNumber + ": " + e.getMessage(), e);
                }
            }
        }
        if (newCount == 0) {
            lastBatchSize = 0;
            loadNanos = System.nanoTime() - start;
            return 0;
        }
        if (policy == ThresholdPolicy.PAPER_MIN_ALL_SINGLETONS && pendingBatch)
            throw new IllegalStateException("Dynamic policy: mine the pending batch before appending another");
        // Step 2: check every addition for overflow before committing anything.
        long nextThreshold = threshold;
        try {
            if (policy == ThresholdPolicy.PAPER_MIN_ALL_SINGLETONS && previousMinimum != null)
                nextThreshold = Math.addExact(threshold, previousMinimum);
            for (Map.Entry<Integer, History> item : delta.entrySet()) {
                History old = histories.get(item.getKey());
                if (old != null) {
                    Math.addExact(old.total, item.getValue().total);
                    Math.addExact(old.twu, item.getValue().twu);
                }
            }
        } catch (ArithmeticException e) {
            throw new IOException("Update would overflow; state unchanged", e);
        }
        // Step 3: commit; new TIDs are larger than all old ones, so appending keeps arrays sorted.
        for (Map.Entry<Integer, History> item : delta.entrySet()) {
            History old = histories.get(item.getKey()), add = item.getValue();
            if (old == null) {
                histories.put(item.getKey(), add);
            } else {
                for (int i = 0; i < add.size; i++) old.add(add.tids[i], add.utils[i]);
                old.total += add.total;
                old.twu += add.twu;
                old.lastTid = add.lastTid;
            }
        }
        transactionCount += newCount;
        threshold = nextThreshold;
        lastBatchSize = newCount;
        batchCount++;
        pendingBatch = true;
        inputs.add(path);
        loadNanos = System.nanoTime() - start;
        return newCount;
    }

    /**
     * One-shot run: new session with a fixed threshold, one batch, one mine.
     *
     * @param input               SPMF utility database
     * @param output              file that receives the HUIs
     * @param minUtility          minimum utility threshold, positive
     * @param maxR                reinduction window W, nonnegative
     * @param useRemainingUtility whether the remaining-utility bound may cut branches
     * @throws IOException if a file cannot be read or written
     */
    public void runAlgorithm(String input, String output, long minUtility, int maxR,
                             boolean useRemainingUtility) throws IOException {
        if (minUtility <= 0 || maxR < 0) throw new IllegalArgumentException("Invalid threshold or maxR");
        Path in = Path.of(input).toAbsolutePath().normalize();
        Path out = Path.of(output).toAbsolutePath().normalize();
        if (in.equals(out) || (Files.exists(out) && Files.isSameFile(in, out)))
            throw new IllegalArgumentException("Input and output must differ");
        initialize(minUtility, maxR, useRemainingUtility, ThresholdPolicy.FIXED);
        appendBatch(input);
        mine(output);
    }

    /**
     * Mine a fresh HUI snapshot of the whole history at the current threshold, without reopening
     * any appended input file.
     *
     * @param output file that receives the HUIs ({@code items #UTIL: u} per line)
     * @throws IOException if the output cannot be written
     */
    public void mine(String output) throws IOException {
        requireSession();
        Path out = Path.of(output).toAbsolutePath().normalize();
        for (Path input : inputs)
            if (input.equals(out) || (Files.exists(input) && Files.exists(out) && Files.isSameFile(input, out)))
                throw new IllegalArgumentException("Output must differ from all appended inputs");
        huiCount = joinAttempts = visitedNodes = prunedBranches = 0;
        long start = System.nanoTime();

        // Step 1: active items (RC >= 0) that pass the TWU filter.
        List<Integer> kept = new ArrayList<>();
        for (Map.Entry<Integer, History> entry : histories.entrySet()) {
            History h = entry.getValue();
            if ((!relevanceFilter || transactionCount - h.lastTid <= maxR)
                    && (!twuFilter || h.twu >= threshold)) kept.add(entry.getKey());
        }
        // Step 2: sort them in the chosen total order (ties broken by identifier).
        Comparator<Integer> byId = Integer::compare;
        Comparator<Integer> comparator = switch (itemOrder) {
            case ID -> byId;
            case TWU_ASC -> Comparator.<Integer>comparingLong(i -> histories.get(i).twu).thenComparing(byId);
            case UTILITY_ASC -> Comparator.<Integer>comparingLong(i -> histories.get(i).total).thenComparing(byId);
        };
        kept.sort(comparator);
        int n = kept.size();
        activeItemCount = n;
        order = new int[n];
        for (int j = 0; j < n; j++) order[j] = kept.get(j);

        // Step 3: singleton lists; remaining utility = utility of the active items later in the order,
        // accumulated per TID while walking the order backwards.
        singletons = new Vertical[n];
        long[] suffix = new long[transactionCount + 1];
        for (int j = n - 1; j >= 0; j--) {
            History h = histories.get(order[j]);
            Vertical v = new Vertical(h.size);
            for (int k = 0; k < h.size; k++) {
                int tid = h.tids[k];
                v.add(tid, h.utils[k], suffix[tid]);
                suffix[tid] = Math.addExact(suffix[tid], h.utils[k]);
            }
            singletons[j] = v;
        }
        prefix = new int[Math.max(1, n)];
        prepareNanos = System.nanoTime() - start;

        // Step 4: search from the empty prefix with the chosen strategy.
        Path parent = out.getParent();
        if (parent != null) Files.createDirectories(parent);
        start = System.nanoTime();
        try (BufferedWriter outputWriter = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            writer = outputWriter;
            if (search == SearchStrategy.DFS) explore(null, 0, 0);
            else exploreBreadthFirst();
        } finally {
            writer = null;
            mineNanos = System.nanoTime() - start;
        }
        // Step 5: remember the minimum singleton utility for the paper threshold policy.
        OptionalLong minimum = getMinimumSingletonUtility();
        previousMinimum = minimum.isPresent() ? minimum.getAsLong() : null;
        pendingBatch = false;
    }

    /**
     * Visit every extension of the prefix with the items at positions {@code start..n-1}.
     *
     * @param parent list of the current prefix, or null for the empty prefix
     * @param depth  number of items in the prefix
     * @param start  first order position that may be appended
     * @throws IOException if the output cannot be written or the thread is interrupted
     */
    private void explore(Vertical parent, int depth, int start) throws IOException {
        for (int j = start; j < order.length; j++) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Mining interrupted");
            // Step 1: list of prefix + item j (the singleton itself for the empty prefix).
            Vertical child = singletons[j];
            if (parent != null) {
                joinAttempts++;
                child = join(parent, child);
                if (child == null) continue; // no common transaction
            }
            visitedNodes++;
            prefix[depth] = order[j];
            // Step 2: output depends only on the exact utility.
            if (child.total >= threshold) write(depth + 1, child.total);
            // Step 3: extension depends only on the upper bound.
            if (j + 1 < order.length) {
                if (!pruning || child.bound >= threshold) explore(child, depth + 1, j + 1);
                else prunedBranches++;
            }
        }
    }

    /**
     * One itemset waiting in a breadth-first level: its items, the order position of its last item,
     * and its vertical list.
     *
     * @param items items of the itemset, in enumeration order
     * @param last  order position of the last item
     * @param list  vertical list of the itemset
     */
    private record Node(int[] items, int last, Vertical list) {
    }

    /**
     * Breadth-first (level-wise) traversal of the same itemset tree as {@link #explore}: level k holds
     * every itemset of size k whose branch was not pruned. Output and pruning rules are identical to
     * the depth-first search; only the visiting order and the number of lists held in memory differ.
     *
     * @throws IOException if the output cannot be written or the thread is interrupted
     */
    private void exploreBreadthFirst() throws IOException {
        // Step 1: level 1 = the singletons.
        List<Node> level = new ArrayList<>();
        for (int j = 0; j < order.length; j++) {
            visitedNodes++;
            int[] items = {order[j]};
            Vertical list = singletons[j];
            if (list.total >= threshold) write(items, list.total);
            if (j + 1 < order.length) {
                if (!pruning || list.bound >= threshold) level.add(new Node(items, j, list));
                else prunedBranches++;
            }
        }
        // Step 2: build level k+1 from level k until no branch remains.
        while (!level.isEmpty()) {
            List<Node> next = new ArrayList<>();
            for (Node node : level) {
                for (int j = node.last() + 1; j < order.length; j++) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Mining interrupted");
                    joinAttempts++;
                    Vertical child = join(node.list(), singletons[j]);
                    if (child == null) continue; // no common transaction
                    visitedNodes++;
                    int[] items = Arrays.copyOf(node.items(), node.items().length + 1);
                    items[items.length - 1] = order[j];
                    if (child.total >= threshold) write(items, child.total);
                    if (j + 1 < order.length) {
                        if (!pruning || child.bound >= threshold) next.add(new Node(items, j, child));
                        else prunedBranches++;
                    }
                }
            }
            level = next;
        }
    }

    /**
     * Join the list of a prefix X with the singleton list of a later item y by merging their sorted
     * TID arrays. In each common transaction, u(Xy) = u(X) + u(y) and the remaining utility is that
     * of y (the items after y).
     *
     * @param x list of the prefix
     * @param y singleton list of the appended item
     * @return list of X ∪ {y}, or null if they share no transaction
     */
    private static Vertical join(Vertical x, Vertical y) {
        Vertical z = new Vertical(Math.min(x.size, y.size));
        int a = 0, b = 0;
        while (a < x.size && b < y.size) {
            int ta = x.tids[a], tb = y.tids[b];
            if (ta < tb) a++;
            else if (ta > tb) b++;
            else {
                z.add(ta, Math.addExact(x.utils[a], y.utils[b]), y.rests[b]);
                a++;
                b++;
            }
        }
        return z.size == 0 ? null : z;
    }

    /**
     * Write the current prefix as one output line.
     *
     * @param length  number of items in the prefix
     * @param utility exact utility of the prefix
     * @throws IOException if the output cannot be written
     */
    private void write(int length, long utility) throws IOException {
        write(length == prefix.length ? prefix : Arrays.copyOf(prefix, length), utility);
    }

    /**
     * Write one itemset as an output line.
     *
     * @param items   items of the itemset
     * @param utility exact utility of the itemset
     * @throws IOException if the output cannot be written
     */
    private void write(int[] items, long utility) throws IOException {
        line.setLength(0);
        for (int item : items) line.append(item).append(' ');
        line.append("#UTIL: ").append(utility);
        writer.write(line.toString());
        writer.newLine();
        huiCount++;
    }
}
