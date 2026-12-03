package experiments;

import algorithms.imhui.AlgoIMHUI;
import algorithms.sum.AlgoSUMSafe;
import java.nio.file.*;
import java.util.*;

public class CheckSUMSafe {
    private static int cases;
    private static Path ROOT;
    private static final AlgoSUMSafe REUSED = new AlgoSUMSafe();

    /** IM-HUI instance reused across cases (it has no recency window). */
    private static final AlgoIMHUI IMHUI = new AlgoIMHUI();

    /** Number of SUM-Safe component combinations checked per case. */
    private static int variants;

    /**
     * Check one database: every SUM-Safe component combination (item order × search strategy ×
     * TWU filter × RU pruning) must return exactly the oracle's itemsets and utilities; IM-HUI must
     * match the oracle without a recency window.
     *
     * @param lines     transactions in SPMF format
     * @param threshold minimum utility
     * @param window    reinduction window W
     * @throws Exception if a run fails or disagrees with the oracle
     */
    private static void check(List<String> lines, long threshold, int window) throws Exception {
        Files.write(ROOT.resolve("input.txt"), lines);
        Map<String, Long> expected = CheckSumCorrectness.oracle(lines, threshold, window);
        variants = 0;
        for (AlgoSUMSafe.ItemOrder order : AlgoSUMSafe.ItemOrder.values())
            for (AlgoSUMSafe.SearchStrategy search : AlgoSUMSafe.SearchStrategy.values())
                for (boolean twu : new boolean[]{false, true})
                    for (boolean pruning : new boolean[]{false, true}) {
                        REUSED.setItemOrder(order);
                        REUSED.setSearchStrategy(search);
                        REUSED.setTwuFilter(twu);
                        REUSED.runAlgorithm(ROOT.resolve("input.txt").toString(), ROOT.resolve("output.txt").toString(),
                                threshold, window, pruning);
                        Map<String, Long> actual = CheckSumCorrectness.readOutput(ROOT.resolve("output.txt"));
                        if (!expected.equals(actual)) throw new AssertionError("Case " + cases + " order=" + order
                                + " search=" + search + " twu=" + twu + " pruning=" + pruning + "\n" + lines
                                + "\nexpected=" + expected + "\nactual=" + actual);
                        if (REUSED.huiCount != actual.size()) throw new AssertionError("HUI count");
                        variants++;
                    }
        // Restore the defaults for later callers.
        REUSED.setItemOrder(AlgoSUMSafe.ItemOrder.TWU_ASC);
        REUSED.setSearchStrategy(AlgoSUMSafe.SearchStrategy.DFS);
        REUSED.setTwuFilter(true);
        // IM-HUI solves the task without recency: compare with the oracle at an unbounded window.
        Map<String, Long> all = CheckSumCorrectness.oracle(lines, threshold, Integer.MAX_VALUE);
        IMHUI.runAlgorithm(ROOT.resolve("input.txt").toString(), ROOT.resolve("imhui.txt").toString(), threshold);
        Map<String, Long> imhui = CheckSumCorrectness.readOutput(ROOT.resolve("imhui.txt"));
        if (!all.equals(imhui)) throw new AssertionError("IM-HUI case " + cases + "\n" + lines
                + "\nexpected=" + all + "\nactual=" + imhui);
        cases++;
    }

    public static void main(String[] args) throws Exception {
        ROOT = Files.createTempDirectory(Path.of("build"), "safe-checks-");
        check(Files.readAllLines(Path.of("datasets/DB_Utility.txt")), 30, 10);
        check(List.of("1:10:10", "1:5:5"), 10, 10);
        check(List.of("1:10:10", "2:1:1", "2:1:1"), 10, 1);
        check(List.of("1 2 3:12:4 4 4"), 10, 10);
        check(List.of("1:10:10", "2:1:1"), 10, 1);
        check(List.of("1:5:5", "2:1:1", "2:1:1", "1:7:7"), 10, 1);
        check(List.of(), 10, 0);
        check(List.of("@metadata", "#comment", "", "1 2:0:0 0"), 1, 0);
        check(List.of("1 2:4000000000:2000000000 2000000000"), 3000000000L, 10);
        Random random = new Random(20261021);
        int prefixes = 0;
        for (int k = 0; k < 500; k++) {
            List<String> lines = new ArrayList<>();
            int count = 1 + random.nextInt(10);
            long threshold = 1 + random.nextInt(100);
            int window = random.nextInt(12);
            for (int t = 0; t < count; t++) {
                List<Integer> items = new ArrayList<>();
                for (int i = 1; i <= 7; i++) if (random.nextBoolean()) items.add(i);
                if (items.isEmpty()) items.add(1);
                Collections.shuffle(items, random);
                StringJoiner ids = new StringJoiner(" "), values = new StringJoiner(" ");
                long sum = 0;
                for (int item : items) {
                    int value = random.nextInt(16);
                    ids.add("" + item); values.add("" + value); sum += value;
                }
                lines.add(ids + ":" + sum + ":" + values);
                check(lines, threshold, window);
                prefixes++;
            }
        }
        int rejected = 0;
        for (String invalid : List.of("1 1:2:1 1", "1:5:4", "1:-1:-1", "1 2:4:4", "1:2")) {
            Files.writeString(ROOT.resolve("invalid.txt"), invalid);
            try {
                REUSED.runAlgorithm(ROOT.resolve("invalid.txt").toString(), ROOT.resolve("invalid.out").toString(), 1, 1, true);
                throw new AssertionError("Accepted invalid input: " + invalid);
            } catch (java.io.IOException expected) { rejected++; }
        }
        String report = "PASS: 9 fixed cases + " + prefixes + " prefixes from 500 random databases.\n"
                + "All " + variants + " SUM-Safe component variants (3 item orders x DFS/BFS x TWU on/off x RU on/off)\n"
                + "and IM-HUI (no recency window) match the exhaustive oracle (itemsets AND utility).\n"
                + "Same miner instance reused across calls; invalid inputs rejected: " + rejected + ".\n"
                + "Seed=20261021. RC>=0; nonnegative full-history utility.\n"
                + "This section tests cold-start prefixes; retained-state updates are checked separately.\n";
        Files.writeString(ROOT.resolve("report.txt"), report);
        System.out.print(report);
        System.out.println("Working files: " + ROOT);
    }
}
