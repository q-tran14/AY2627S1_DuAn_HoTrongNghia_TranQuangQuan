package experiments;

import algorithms.sum.AlgoSUMSafe;
import ca.pfv.spmf.algorithms.frequentpatterns.rminer_sminer.AlgoScentedUtilityMiner;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Portable entry point shared by CMD and PowerShell through run.cmd. */
public final class StudyCLI {
    /**
     * Run the command and report configuration/input errors without a stack trace.
     * @param args command name followed by command-specific arguments
     * @throws Exception if an unexpected execution failure occurs
     */
    public static void main(String[] args) throws Exception {
        try {
            // Without arguments in an interactive console, show the numbered menu.
            if (args.length == 0 && System.console() != null && System.console().isTerminal()) menu();
            else execute(args);
        } catch (IllegalArgumentException | IOException error) {
            System.err.println("ERROR: " + error.getMessage());
            System.err.println("Use run.cmd help for command syntax.");
            System.exit(2);
        }
    }

    /**
     * Interactive menu: list the commands, ask for the parameters of the chosen one (showing the
     * default in brackets; Enter keeps it), run it, and return to the menu until 0 is chosen.
     *
     * @throws Exception if a chosen command fails unexpectedly
     */
    private static void menu() throws Exception {
        Scanner in = new Scanner(System.in);
        while (true) {
            // Step 1: show the options.
            System.out.println();
            System.out.println("================ SUM-Safe: chon chuc nang ================");
            System.out.println(" 1) demo              Phan vi du: SUM goc / SUM-Safe / oracle");
            System.out.println(" 2) check             Kiem tra SUM-Safe (batch + incremental) voi oracle");
            System.out.println(" 3) incremental-demo  Ba batch, nguong dong 10 -> 14 -> 20");
            System.out.println(" 4) original-check    Tai hien cac sai khac cua SUM goc (exit 1 la du kien)");
            System.out.println(" 5) run               Chay SUM-Safe hoac SUM goc tren mot file");
            System.out.println(" 6) baseline          Chay mot thuat toan (SUM, m-SUM, ULB, EIHI, EFIM, ...)");
            System.out.println(" 7) benchmark         Luoi nguong % x thuat toan, moi luot mot JVM");
            System.out.println(" 8) paper             Lap lai thuc nghiem cua bai bao (Hinh 16-27)");
            System.out.println(" 9) plot              Ve hinh giong bai bao tu ket qua cua muc 8");
            System.out.println("10) pack              Tao dist/SUM-Safe.zip");
            System.out.println("11) help              Cu phap dong lenh day du");
            System.out.println("12) components        Cuoi ky: thay component SUM-Safe + so sanh IM-HUI, EIHI");
            System.out.println("13) plot-components   Ve hinh cho muc 12");
            System.out.println(" 0) thoat");
            String choice = ask(in, "Lua chon", "0");
            // Step 2: collect the parameters of the chosen command.
            List<String> cmd = new ArrayList<>();
            switch (choice) {
                case "0": return;
                case "1": cmd.addAll(List.of("demo", ask(in, "minUtility", "10"))); break;
                case "2": cmd.add("check"); break;
                case "3": cmd.add("incremental-demo"); break;
                case "4": cmd.add("original-check"); break;
                case "5": {
                    String version = ask(in, "Phien ban (safe|original)", "safe");
                    cmd.addAll(List.of("run", version, ask(in, "Input", "datasets/DB_Utility.txt"),
                            ask(in, "Output", "results/local/" + version + ".txt"), ask(in, "minUtility", "30"), ask(in, "maxR", "10")));
                    if (version.equals("safe")) cmd.add(ask(in, "RU pruning (true|false)", "true"));
                    break;
                }
                case "6": {
                    System.out.println("Thuat toan: " + String.join(", ", RunBaseline.ALGORITHMS));
                    String algorithm = ask(in, "Thuat toan", "m-sum");
                    cmd.addAll(List.of("baseline", algorithm, ask(in, "Input", "datasets/mushroom_utility_spmf.txt"),
                            ask(in, "Thu muc output", "results/local/baseline-" + algorithm), ask(in, "minUtility (tuyet doi)", "400000")));
                    String opts = ask(in, "Tuy chon key=value cach nhau boi dau cach (vd maxR=150 batches=5)", "");
                    if (!opts.isBlank()) cmd.addAll(List.of(opts.trim().split("\\s+")));
                    break;
                }
                case "7": {
                    cmd.addAll(List.of("benchmark", ask(in, "Thu muc output", "results/local/bench"),
                            ask(in, "Input", "datasets/foodmart.txt"), ask(in, "Nguong % (vd 0.01,0.02)", "0.01,0.02"),
                            ask(in, "Thuat toan", "sum-safe,m-sum,ulb-miner,fhm,efim,eihi"),
                            "repeats=" + ask(in, "So lan lap", "3"), "timeout=" + ask(in, "Timeout moi luot (giay)", "120"),
                            "xmx=" + ask(in, "Heap JVM con", "2g")));
                    break;
                }
                case "8": {
                    cmd.addAll(List.of("paper", ask(in, "Thu muc output", "results/local/paper"),
                            "parts=" + ask(in, "Phan (threshold,items,incremental,window)", "threshold,items,incremental,window"),
                            "datasets=" + ask(in, "Dataset (accidents,chess,connect,mushroom)", "accidents,chess,connect,mushroom"),
                            "timeout=" + ask(in, "Deadline moi diem (giay)", "120"),
                            "xmx=" + ask(in, "Heap JVM con", "4g"), "W=" + ask(in, "Cua so reinduction W", "150")));
                    break;
                }
                case "9": cmd.addAll(List.of("plot", ask(in, "Thu muc ket qua", "results/local/paper"))); break;
                case "10": cmd.add("pack"); break;
                case "11": cmd.add("help"); break;
                case "12": {
                    cmd.addAll(List.of("components", ask(in, "Thu muc output", "results/local/components"),
                            "parts=" + ask(in, "Phan (components,incremental)", "components,incremental"),
                            "datasets=" + ask(in, "Dataset (chess,mushroom,foodmart,connect)", "chess,mushroom,foodmart,connect"),
                            "repeats=" + ask(in, "So lan lap", "3"), "timeout=" + ask(in, "Deadline moi diem (giay)", "60"),
                            "updates=" + ask(in, "So dot du lieu (incremental)", "5")));
                    break;
                }
                case "13": cmd.addAll(List.of("plot-components", ask(in, "Thu muc ket qua", "results/local/components"))); break;
                default: System.out.println("Lua chon khong hop le."); continue;
            }
            // Step 3: run it; errors are shown and the menu continues.
            System.out.println("> run.cmd " + String.join(" ", cmd));
            try {
                execute(cmd.toArray(String[]::new));
            } catch (IllegalArgumentException | IOException | AssertionError | IllegalStateException error) {
                System.out.println("ERROR: " + error.getMessage());
            }
        }
    }

    /**
     * Ask for one value on the console.
     *
     * @param in           console scanner
     * @param label        prompt text
     * @param defaultValue value used when the user just presses Enter
     * @return the typed value, or the default
     */
    private static String ask(Scanner in, String label, String defaultValue) {
        System.out.print(label + (defaultValue.isEmpty() ? "" : " [" + defaultValue + "]") + ": ");
        System.out.flush();
        if (!in.hasNextLine()) return defaultValue;
        String value = in.nextLine().trim();
        return value.isEmpty() ? defaultValue : value;
    }

    /**
     * Run the figure script with Python ({@code python}, or {@code py} if that is missing).
     *
     * @param folder folder written by the paper command
     * @throws Exception if Python cannot be started or the script fails
     */
    private static void plot(String folder) throws Exception {
        plot("scripts/plot_paper_figures.py", folder);
    }

    /**
     * Run a figure script with Python ({@code python}, or {@code py} if that is missing).
     *
     * @param script path of the Python script
     * @param folder result folder passed to the script
     * @throws Exception if Python cannot be started or the script fails
     */
    private static void plot(String script, String folder) throws Exception {
        for (String python : List.of("python", "py")) {
            Process process;
            try {
                process = new ProcessBuilder(python, script, folder).inheritIO().start();
            } catch (IOException missing) {
                continue; // try the next launcher name
            }
            if (process.waitFor() != 0) throw new IllegalStateException(script + " failed");
            return;
        }
        throw new IllegalStateException("Python 3 not found (python / py); install it with matplotlib");
    }

    /**
     * Dispatch a CLI invocation to the corresponding experiment client.
     * @param args command and its parameters; empty arguments display help
     * @throws Exception if command validation or execution fails
     */
    private static void execute(String[] args) throws Exception {
        String mode = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (mode.equals("--help") || mode.equals("-h")) mode = "help";
        switch (mode) {
            case "demo":
                if (args.length > 2) throw new IllegalArgumentException("demo [minUtility]");
                demo(args.length == 2 ? Long.parseLong(args[1]) : 10);
                break;
            case "check":
                requireLength(args, 1);
                CheckSUMSafe.main(new String[0]);
                CheckIncrementalSUMSafe.main(new String[0]);
                break;
            case "original-check":
                requireLength(args, 1);
                CheckSumCorrectness.main(new String[0]);
                break;
            case "incremental":
                RunIncrementalSUMSafe.main(Arrays.copyOfRange(args, 1, args.length));
                break;
            case "incremental-check":
                requireLength(args, 1);
                CheckIncrementalSUMSafe.main(new String[0]);
                break;
            case "incremental-demo":
                requireLength(args, 1);
                RunIncrementalSUMSafe.main(new String[]{"paper", "results/local/incremental-demo", "10", "1",
                        "datasets/incremental/batch-01.txt", "datasets/incremental/batch-02.txt", "datasets/incremental/batch-03.txt"});
                List<String> cumulative = new ArrayList<>();
                long[] demoThresholds = {10, 14, 20};
                for (int number = 1; number <= 3; number++) {
                    cumulative.addAll(Files.readAllLines(Path.of(String.format(Locale.ROOT, "datasets/incremental/batch-%02d.txt", number))));
                    Map<String, Long> actualBatch = CheckSumCorrectness.readOutput(
                            Path.of(String.format(Locale.ROOT, "results/local/incremental-demo/batch-%02d.txt", number)));
                    if (!actualBatch.equals(CheckSumCorrectness.oracle(cumulative, demoThresholds[number - 1], 1)))
                        throw new AssertionError("Incremental demo mismatch at batch " + number);
                    System.out.println("Batch " + number + " output: " + actualBatch + " | oracle PASS");
                }
                break;
            case "run":
                if (args.length < 6 || args.length > 8)
                    throw new IllegalArgumentException("run safe|original input output minUtility maxR [RU-pruning] [relevance]");
                String version = args[1].toLowerCase(Locale.ROOT);
                if (!version.equals("safe") && !version.equals("original"))
                    throw new IllegalArgumentException("Choose safe or original");
                if (version.equals("original") && args.length != 6)
                    throw new IllegalArgumentException("Component switches belong to safe only");
                for (int i = 6; i < args.length; i++)
                    if (!args[i].equals("true") && !args[i].equals("false"))
                        throw new IllegalArgumentException("Component switches must be true or false");
                long threshold = Long.parseLong(args[4]);
                int window = Integer.parseInt(args[5]);
                validate(args[2], args[3], threshold, window);
                if (version.equals("safe")) {
                    RunSUMSafe.main(new String[]{args[2], args[3], args[4], args[5],
                            args.length >= 7 ? args[6] : "true", args.length == 8 ? args[7] : "true"});
                } else {
                    RunOfficialSum.main(new String[]{args[2], args[3], args[4], args[5]});
                }
                break;
            case "baseline":
                // One algorithm (SUM-Safe, official SUM or an unmodified SPMF baseline) in this JVM.
                RunBaseline.main(Arrays.copyOfRange(args, 1, args.length));
                break;
            case "benchmark":
                // Grid of thresholds x algorithms x repeats, each run in a separate JVM.
                BenchmarkBaselines.main(Arrays.copyOfRange(args, 1, args.length));
                break;
            case "paper":
                // Experiments of Sect. 6 of the SUM paper (Figs. 16-27).
                PaperExperiments.main(Arrays.copyOfRange(args, 1, args.length));
                break;
            case "components":
                // Final-term study: component replacement + incremental comparison with IM-HUI and EIHI.
                ComponentStudy.main(Arrays.copyOfRange(args, 1, args.length));
                break;
            case "plot-components":
                if (args.length > 2) throw new IllegalArgumentException("plot-components [resultFolder]");
                plot("scripts/plot_component_study.py", args.length == 2 ? args[1] : "results/local/components");
                break;
            case "plot":
                if (args.length > 2) throw new IllegalArgumentException("plot [resultFolder]");
                plot(args.length == 2 ? args[1] : "results/local/paper");
                break;
            case "menu":
                requireLength(args, 1);
                menu();
                break;
            case "help":
                if (args.length > 1) throw new IllegalArgumentException("help takes no parameters");
                System.out.println("run.cmd                                Interactive menu (choose a number)");
                System.out.println("run.cmd demo [minUtility]              Compare official SUM / SUM-Safe / oracle");
                System.out.println("run.cmd check                          Check batch AND retained-state SUM-Safe");
                System.out.println("run.cmd original-check                 Reproduce known mismatches (exit 1)");
                System.out.println("run.cmd pack                           Create a clean submission ZIP");
                System.out.println("run.cmd incremental-demo               Three retained batches with dynamic thresholds");
                System.out.println("run.cmd incremental-check              Verify retained state and threshold schedule");
                System.out.println("run.cmd incremental fixed|paper outputDir initialMin maxR [--pruning true|false] batch1 [batch2 ...]");
                System.out.println("run.cmd run safe input output minUtility maxR [RU-pruning] [relevance]");
                System.out.println("run.cmd run original input output minUtility maxR");
                System.out.println("run.cmd baseline algorithm input outputDir minUtility [batches=N maxR=N relevance=true|false pruning=true|false order=twu|id|utility search=dfs|bfs twu=true|false ...]");
                System.out.println("run.cmd benchmark outputDir input percent[,..] algorithm[,..] [repeats=3 timeout=600 xmx=2g batches=N ...]");
                System.out.println("  algorithms: " + String.join(", ", RunBaseline.ALGORITHMS));
                System.out.println("run.cmd paper outputDir [parts=threshold,items,incremental,window datasets=accidents,chess,connect,mushroom timeout=120 xmx=4g W=150]");
                System.out.println("run.cmd plot [resultFolder]                Draw Figs. 16-27 (Python 3 + matplotlib)");
                System.out.println("run.cmd  (no arguments) or run.cmd menu    Interactive numbered menu");
                System.out.println("Paths are relative to the folder containing run.cmd, unless absolute.");
                System.out.println("minUtility/initialMin: positive integer; maxR: nonnegative integer.");
                System.out.println("RU pruning defaults to true. Each incremental file contains NEW transactions only.");
                System.out.println("See README.md for parameters and examples; --help and -h also display this help.");
                break;
            case "pack":
                requireLength(args, 1);
                PackageSubmission.main(new String[0]);
                break;
            default:
                throw new IllegalArgumentException("Unknown command: " + mode + ". Use run.cmd help");
        }
    }

    /**
     * Check that a fixed-arity command received exactly the expected arguments.
     * @param args actual arguments including the command name
     * @param length required argument count
     */
    private static void requireLength(String[] args, int length) {
        if (args.length != length) throw new IllegalArgumentException("Unexpected arguments");
    }

    /**
     * Validate single-run parameters and keep output separate from input.
     * @param input existing input file
     * @param output destination for the mined itemsets
     * @param threshold positive minimum utility
     * @param window nonnegative maximum reinduction count
     * @throws Exception if the configuration or filesystem operation is invalid
     */
    private static void validate(String input, String output, long threshold, int window) throws Exception {
        if (threshold <= 0 || window < 0) throw new IllegalArgumentException("Invalid threshold or maxR");
        Path in = Path.of(input).toAbsolutePath().normalize();
        Path out = Path.of(output).toAbsolutePath().normalize();
        if (!Files.isRegularFile(in)) throw new IllegalArgumentException("Input not found: " + in);
        if (in.equals(out) || (Files.exists(out) && Files.isSameFile(in, out)))
            throw new IllegalArgumentException("Input and output must differ");
        Files.createDirectories(out.getParent());
    }

    /**
     * Compare the preserved SUM baseline and SUM-Safe with exhaustive enumeration.
     * @param threshold positive utility threshold for the three-item example
     * @throws Exception if the input cannot be read or SUM-Safe disagrees with the oracle
     */
    private static void demo(long threshold) throws Exception {
        Path input = Path.of("datasets/counterexamples/triple-only-high.txt");
        Path original = Path.of("results/local/demo/original.txt");
        Path safe = Path.of("results/local/demo/safe.txt");
        validate(input.toString(), original.toString(), threshold, 10);
        List<String> lines = Files.readAllLines(input);
        Map<String, Long> expected = CheckSumCorrectness.oracle(lines, threshold, 10);
        System.out.println("Input: " + input + " | minUtility=" + threshold + " | maxR=10");
        for (String line : lines) System.out.println(line);
        System.out.println("Expected (independent exhaustive oracle): " + expected);
        System.out.println("\nOFFICIAL SPMF SUM (unmodified mining source):");
        AlgoScentedUtilityMiner baseline = new AlgoScentedUtilityMiner();
        baseline.runAlgorithm(input.toString(), original.toString(), threshold, 10);
        if (baseline.endTimestamp == 0) throw new IllegalStateException("Official SUM incomplete");
        baseline.printStats();
        Map<String, Long> actual = CheckSumCorrectness.readOutput(original);
        System.out.println("Actual: " + actual);
        System.out.println(expected.equals(actual) ? "MATCH for this input" : "MISMATCH: original SUM differs from oracle");
        System.out.println("\nSUM-SAFE (experimental correction):");
        AlgoSUMSafe corrected = new AlgoSUMSafe();
        corrected.runAlgorithm(input.toString(), safe.toString(), threshold, 10, true);
        Map<String, Long> fixed = CheckSumCorrectness.readOutput(safe);
        System.out.println("Actual: " + fixed);
        if (!expected.equals(fixed)) throw new AssertionError("SUM-Safe mismatch");
        System.out.println("PASS: SUM-Safe matches oracle (itemsets AND utility)");
        String report = "Input: " + String.join("; ", lines) + "\nminUtility=" + threshold + ", maxR=10\n"
                + "Expected: " + expected + "\nOfficial SUM: " + actual + "\nSUM-Safe: " + fixed
                + "\nSUM-Safe matches: " + expected.equals(fixed) + "\n";
        Files.writeString(Path.of("results/local/demo/report.txt"), report);
        System.out.println("Outputs: " + original + " | " + safe);
    }
}
