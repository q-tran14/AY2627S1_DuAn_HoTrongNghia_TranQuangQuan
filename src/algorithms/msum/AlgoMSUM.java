package algorithms.msum;

import ca.pfv.spmf.algorithms.frequentpatterns.ulbminer.AlgoULBMiner;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * m-SUM: ULB-Miner with the reinduction counter of SUM, as described in Sect. 6.1 of
 * Sra &amp; Chand (2024): "The m-SUM algorithm incorporates the concept of a reinduction
 * counter into an existing list-based mining algorithm, that is, the ULB-miner".
 *
 * <p>The paper does not publish m-SUM code, so this is the project's reconstruction.
 * The unmodified SPMF {@link AlgoULBMiner} is used as the list-based miner; the
 * reinduction counter is applied before it:</p>
 * <ol>
 *   <li>First scan: record, for every item, the TID of its last occurrence.</li>
 *   <li>At the end of the database (N transactions), item i is active iff
 *       {@code RC(i) = W - (N - lastTid(i)) >= 0}, the same boundary as the SPMF SUM source
 *       and SUM-Safe.</li>
 *   <li>Second scan: remove inactive items from every transaction, recompute the transaction
 *       utility from the remaining items, drop empty transactions, and write the result to a
 *       temporary file.</li>
 *   <li>Run ULB-Miner on that file with the same threshold.</li>
 * </ol>
 * <p>Removing inactive items does not change the utility of any itemset made only of active items,
 * so the output equals the set of HUIs whose items are all active, i.e. the task solved by SUM-Safe.
 * Recomputing TU after the removal tightens the TWU of the remaining items (a valid upper bound).
 * The time of both scans and of writing the temporary file is part of m-SUM's measured time.</p>
 */
public final class AlgoMSUM {
    /** Number of transactions read in the last run. */
    public int transactionCount;

    /** Number of distinct items seen in the last run. */
    public int itemCount;

    /** Number of items with RC &gt;= 0 at the end of the database in the last run. */
    public int activeItemCount;

    /** Number of HUIs written by ULB-Miner in the last run. */
    public int huiCount;

    /** Number of join candidates reported by ULB-Miner in the last run. */
    public int candidateCount;

    /** Wall-clock time of the reinduction filtering (both scans and temp file), in milliseconds. */
    public double filterMillis;

    /** Wall-clock time of the ULB-Miner call, in milliseconds. */
    public double mineMillis;

    /**
     * Mine all HUIs whose items are all active under the reinduction counter.
     *
     * @param input      SPMF utility database ({@code items:TU:utilities} per line)
     * @param output     file that receives the HUIs ({@code items #UTIL: u})
     * @param minUtility absolute minimum utility threshold (int, as ULB-Miner requires)
     * @param maxR       window W of the reinduction counter; must be &gt;= 0
     * @throws IOException if a file cannot be read or written
     */
    public void runAlgorithm(String input, String output, int minUtility, int maxR) throws IOException {
        if (minUtility <= 0 || maxR < 0) throw new IllegalArgumentException("Invalid threshold or W");
        long start = System.nanoTime();

        // Step 1: first scan, last TID of every item (TIDs count transactions, starting at 1).
        Map<Integer, Integer> lastTid = new HashMap<>();
        int tid = 0;
        try (BufferedReader reader = Files.newBufferedReader(Path.of(input), StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (skip(line)) continue;
                tid++;
                for (String item : line.substring(0, line.indexOf(':')).trim().split("\\s+"))
                    lastTid.put(Integer.parseInt(item), tid);
            }
        }
        transactionCount = tid;
        itemCount = lastTid.size();

        // Step 2: reinduction counter at the end of the database; keep items with RC >= 0.
        final int n = tid;
        lastTid.values().removeIf(last -> maxR - (n - last) < 0);
        activeItemCount = lastTid.size();

        // Step 3: second scan, write the database projected on the active items.
        Path filtered = Files.createTempFile("msum-", ".txt");
        try {
            try (BufferedReader reader = Files.newBufferedReader(Path.of(input), StandardCharsets.UTF_8);
                 BufferedWriter writer = Files.newBufferedWriter(filtered, StandardCharsets.UTF_8)) {
                String line;
                StringBuilder items = new StringBuilder(), utilities = new StringBuilder();
                while ((line = reader.readLine()) != null) {
                    if (skip(line)) continue;
                    String[] fields = line.split(":");
                    String[] ids = fields[0].trim().split("\\s+");
                    String[] values = fields[2].trim().split("\\s+");
                    items.setLength(0);
                    utilities.setLength(0);
                    long tu = 0;
                    // Keep only active items and recompute the transaction utility.
                    for (int i = 0; i < ids.length; i++) {
                        if (!lastTid.containsKey(Integer.parseInt(ids[i]))) continue;
                        if (items.length() > 0) { items.append(' '); utilities.append(' '); }
                        items.append(ids[i]);
                        utilities.append(values[i]);
                        tu += Long.parseLong(values[i]);
                    }
                    if (items.length() == 0) continue; // a transaction without active items cannot support a HUI
                    writer.write(items + ":" + tu + ":" + utilities);
                    writer.newLine();
                }
            }
            filterMillis = (System.nanoTime() - start) / 1e6;

            // Step 4: run the unmodified ULB-Miner on the projected database.
            long mineStart = System.nanoTime();
            AlgoULBMiner ulb = new AlgoULBMiner();
            ulb.runAlgorithm(filtered.toString(), output, minUtility);
            mineMillis = (System.nanoTime() - mineStart) / 1e6;
            huiCount = ulb.huiCount;
            candidateCount = ulb.candidateCount;
        } finally {
            // Step 5: remove the temporary projected database.
            Files.deleteIfExists(filtered);
        }
    }

    /**
     * Tell whether a line is blank or metadata, which SPMF readers ignore.
     *
     * @param line one line of the input file
     * @return true if the line does not describe a transaction
     */
    private static boolean skip(String line) {
        return line.isEmpty() || line.charAt(0) == '#' || line.charAt(0) == '%' || line.charAt(0) == '@';
    }
}
