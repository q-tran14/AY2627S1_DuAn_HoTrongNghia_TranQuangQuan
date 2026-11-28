package experiments;

import algorithms.sum.AlgoSUMSafe;
import java.util.Locale;

public class RunSUMSafe {
    public static void main(String[] args) throws Exception {
        if (args.length != 5 && args.length != 6)
            throw new IllegalArgumentException("input output minUtility maxR pruning relevance");
        if (args.length == 6 && !args[5].equals("true") && !args[5].equals("false"))
            throw new IllegalArgumentException("Relevance must be true or false");
        AlgoSUMSafe algorithm = new AlgoSUMSafe();
        algorithm.setRelevanceFilter(args.length == 5 || Boolean.parseBoolean(args[5]));
        algorithm.runAlgorithm(args[0], args[1], Long.parseLong(args[2]),
                Integer.parseInt(args[3]), Boolean.parseBoolean(args[4]));
        System.out.println("SUM-Safe (experimental), RU pruning=" + args[4] + "; relevance=" + algorithm.isRelevanceFilter());
        System.out.printf(Locale.ROOT,
                "HUI=%d joins=%d nodes=%d pruned=%d load_ms=%.3f prepare_ms=%.3f mine_ms=%.3f%n",
                algorithm.huiCount, algorithm.joinAttempts, algorithm.visitedNodes, algorithm.prunedBranches,
                algorithm.loadNanos / 1e6, algorithm.prepareNanos / 1e6, algorithm.mineNanos / 1e6);
    }
}
