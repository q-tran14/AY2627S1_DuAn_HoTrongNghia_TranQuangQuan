# SUM-Safe — kiểm chứng SUM và khai phá HUI

Đề tài: **Research and Development of Solutions for Mining High-Utility Itemsets from Incremental Datasets**.

Sinh viên: Hồ Trọng Nghĩa – 520K0163; Trần Quang Quân – 520H0569. Giảng viên: Nguyễn Chí Thiện.

Bộ này tập trung vào kiểm chứng cơ chế khai phá của cài đặt SUM phân phối bởi SPMF và bản Java thử nghiệm SUM-Safe. Đã có mining kernel theo utility không âm, relevance của singleton, cập nhật giữ lịch sử qua các batch trong cùng tiến trình và chính sách tăng ngưỡng theo cách diễn giải công thức mục 4.3 của paper. Cách chọn minimum và giới hạn được ghi trong docs/INCREMENTAL_API.md; chưa có lưu/khôi phục phiên ra đĩa.

## Chạy bằng CMD hoặc PowerShell

Giải nén ZIP trước khi chạy. Cần **JDK 25**, không chỉ JRE. Không cần Maven, Gradle, mạng, PowerShell script hay Set-ExecutionPolicy.

**Cách mở CMD đúng thư mục sau khi giải nén:**

1. Mở thư mục `SUM-Safe` bằng File Explorer. Đây là thư mục có file `run.cmd` và `README.md` này.
2. Nhấn vào thanh địa chỉ của File Explorer, nhập `cmd` rồi nhấn Enter.
3. Trong cửa sổ CMD vừa mở, chạy:

```bat
run.cmd demo
run.cmd check
run.cmd incremental-demo
```

Nếu dùng PowerShell, mở terminal tại chính thư mục có file `run.cmd`, rồi chạy:

```powershell
.\run.cmd demo
.\run.cmd check
.\run.cmd incremental-demo
```

Thư mục có thể nằm ở bất kỳ ổ đĩa hoặc vị trí nào. run.cmd tự xác định vị trí của nó và dùng thư mục đó làm gốc cho các đường dẫn tương đối; không cần sửa source theo đường dẫn máy người chạy. Mỗi lần gọi run.cmd, script tạo build/classes nếu cần, biên dịch source rồi thực hiện lệnh đã chọn.

run.cmd tìm JDK qua SUM_JDK, JAVA_HOME, PATH, rồi JDK đi kèm extension Java của VS Code. Nếu không tìm thấy, script dừng và báo lỗi. Khi đó:

- Nếu máy chưa có JDK, cài JDK 25.
- Nếu máy đã có JDK nhưng script không tìm thấy, đặt SUM_JDK bằng đường dẫn thực tế đến thư mục JDK có cả bin/javac.exe và bin/java.exe.

Ví dụ cú pháp trong CMD, **phải thay DUONG_DAN_THUC_TE_DEN_THU_MUC_JDK bằng vị trí JDK trên máy đang chạy**:

```bat
set "SUM_JDK=DUONG_DAN_THUC_TE_DEN_THU_MUC_JDK"
run.cmd demo
```

Thiết lập set chỉ áp dụng trong cửa sổ CMD hiện tại. Vị trí cài JDK và vị trí đặt dự án có thể ở hai ổ đĩa khác nhau. Script biên dịch với --release 25, heap chạy giới hạn 512 MB.

## Các lệnh

| Lệnh | Mục đích |
|---|---|
| run.cmd demo | Source SPMF nguyên gốc → phản ví dụ → SUM-Safe → oracle |
| run.cmd demo 8 | Cùng input, đổi ngưỡng xuống 8 để đối chiếu |
| run.cmd check | Cả bộ kiểm tra batch và cập nhật giữ trạng thái |
| run.cmd incremental-demo | Thêm 3 batch, ngưỡng động 10 → 14 → 20, đối chiếu oracle |
| run.cmd incremental-check | Kiểm tra state, threshold, reinduction và cập nhật lỗi |
| run.cmd incremental fixed results/local/session 10 1 datasets/incremental/batch-01.txt datasets/incremental/batch-02.txt | Thêm lần lượt hai file với ngưỡng cố định |
| run.cmd incremental paper results/local/session-paper 10 1 datasets/incremental/batch-01.txt datasets/incremental/batch-02.txt | Thêm lần lượt hai file với ngưỡng động |
| run.cmd original-check | Tái hiện các sai khác đã biết trên bản local của SUM; exit 1 là dự kiến |
| run.cmd run safe datasets/DB_Utility.txt results/local/safe.txt 30 10 | Chạy bản sửa |
| run.cmd run safe datasets/DB_Utility.txt results/local/no-prune.txt 30 10 false | Bản sửa, tắt quyết định cắt RU |
| run.cmd run original datasets/DB_Utility.txt results/local/original.txt 30 10 | Chạy source SPMF chính thức |
| run.cmd pack | Tạo một file ZIP thông thường: dist/SUM-Safe.zip |

Trong PowerShell thêm `.\` trước `run.cmd`. Nếu tên input/output có dấu cách, đặt trong dấu nháy kép. Các tham số run lần lượt là phiên bản, input, output, minUtility, maxR và tùy chọn cắt RU của bản safe.

## Tùy chỉnh dữ liệu và tham số

Các lệnh demo dùng cấu hình có sẵn để minh họa. Dùng `run` hoặc `incremental` khi muốn chọn dữ liệu và tham số; không cần sửa source Java.

| Tham số | Có thể chọn | Ý nghĩa |
|---|---|---|
| `safe` / `original` | Bản nhóm viết / source SUM gốc | Chọn phương pháp chạy một lần |
| `input`, `output` | Đường dẫn tương đối hoặc tuyệt đối | Đổi dataset và nơi ghi tập HUI |
| `minUtility` | Số nguyên dương | Ngưỡng utility tuyệt đối, không phải phần trăm |
| `maxR` | Số nguyên không âm | Số giao dịch vắng mặt tối đa kể từ lần xuất hiện cuối của từng item |
| RU pruning | `true` hoặc `false`, mặc định `true` | Bật/tắt quyết định cắt nhánh bằng remaining utility của SUM-Safe |
| Policy incremental | `fixed` hoặc `paper` | Giữ ngưỡng hoặc tăng theo MIN_ALL_SINGLETONS đã mô tả |
| Danh sách batch | Một hoặc nhiều file, theo thứ tự | Mỗi file chỉ chứa các giao dịch mới |

Chạy một lần, chọn ngưỡng 30, maxR 10, tắt RU; đường dẫn output có dấu cách:

```bat
run.cmd run safe datasets/DB_Utility.txt "results/local/my run.txt" 30 10 false
```

Chạy cập nhật, giữ ngưỡng 10, maxR 1, tắt RU:

```bat
run.cmd incremental fixed results/local/custom-fixed 10 1 --pruning false datasets/incremental/batch-01.txt datasets/incremental/batch-02.txt
```

Chạy cùng dữ liệu với ngưỡng động và RU bật:

```bat
run.cmd incremental paper results/local/custom-paper 10 1 --pruning true datasets/incremental/batch-01.txt datasets/incremental/batch-02.txt
```

`--pruning` phải đặt trước danh sách file batch. Nếu bỏ tùy chọn này, RU được bật như các lệnh cũ. CSV `batches.csv` ghi ngưỡng thực dùng và cột `pruning`. Thay đổi thứ tự hoặc nội dung batch sẽ thay đổi lịch sử và có thể thay đổi kết quả.

Các tham số còn lại dùng **theo vị trí** đúng cú pháp; hiện chưa có các cờ `--input`, `--min-utility`, menu tương tác hoặc file cấu hình JSON. `maxR=0` giữ những item có mặt trong giao dịch cuối. Mỗi lệnh incremental tạo một phiên RAM mới; các batch trong cùng lệnh chia sẻ lịch sử.

Xem trợ giúp bằng `run.cmd help`, `run.cmd --help` hoặc `run.cmd -h`. Trong PowerShell thêm `.\` trước `run.cmd`. Tham số sai được báo bằng `ERROR` và mã thoát 2; `original-check` dùng mã 1 để thể hiện các sai khác đã biết của baseline.

Phân tích số liệu pilot đã lưu (Python 3, không cần cài thư viện ngoài):

```bat
python scripts/analyze_results.py --output-dir results/local/analysis
```

Đây là phân tích lại CSV lịch sử, không phải chạy benchmark mới. `--output-dir` nhận đường dẫn tương đối tính từ SUM-Safe hoặc đường dẫn tuyệt đối.

Giới hạn tùy chỉnh hiện tại: heap 512 MB được đặt trong `run.cmd`; seed và số database của bộ kiểm chứng được đặt trong source test. Script pilot hiện cố định prefix 200 giao dịch, top 12 item, ngưỡng 5% và ba lượt đo; các giá trị này chưa được đưa thành option CLI. Kích thước mỗi batch do bạn chuẩn bị trong các file đầu vào.

Ví dụ hai giao dịch giải thích trong báo cáo có thể chạy bằng:

```bat
run.cmd run original datasets/examples/two-transactions.txt results/local/two-original.txt 8 10
run.cmd run safe datasets/examples/two-transactions.txt results/local/two-safe.txt 8 10
```

Cả hai bản trả `1 3 #UTIL: 9`. Đây là ví dụ minh họa cách lập map và ghép itemset; phản ví dụ bỏ sót vẫn dùng file triple-only-high trong lệnh demo.

Dữ liệu input theo định dạng SPMF: `itemIDs:transactionUtility:itemUtilities`. ID là số nguyên dương, không trùng trong một giao dịch; utility không âm, số lượng utility khớp số item, và transactionUtility bằng tổng itemUtilities.

## Baseline và benchmark

Các baseline SPMF nằm nguyên vẹn trong `vendor/spmf` (nguồn gốc và SHA-256 ở `vendor/BASELINES.json`). Hai client mới gọi chúng mà không sửa source:

- `experiments.RunBaseline`: chạy **một** thuật toán trong JVM hiện tại, đo thời gian, peak heap (lấy mẫu) và đọc lại tập HUI.
- `experiments.BenchmarkBaselines`: chạy lưới ngưỡng × thuật toán × số lần lặp, **mỗi lượt một JVM riêng**, có timeout, ghi CSV và kiểm tra các thuật toán cùng bài toán có trả về cùng tập HUI hay không.

| Tên | Lớp server | Ghi chú |
|---|---|---|
| `sum-safe` | `algorithms.sum.AlgoSUMSafe` | `maxR`, `pruning`, `policy=fixed\|paper` |
| `sum-original` | SPMF `AlgoScentedUtilityMiner` | Chỉ chạy 1 lần; đã biết có thể bỏ sót HUI |
| `ulb-miner`, `hui-miner`, `fhm`, `efim`, `imefim` | SPMF, HUIM tĩnh | Với `batches>1`: chạy lại từ đầu trên từng prefix tích lũy |
| `eihi`, `hui-list-ins` | SPMF, HUIM gia tăng | Với `batches>1`: cùng một object nhận dải dòng mới |
| `fhm-freq` | SPMF `AlgoFHM_Freq` | Cần `minsupp=F`; HUI kèm ràng buộc support |
| `fhmds`, `fhmds-naive` | SPMF, top-k cửa sổ trượt | Cần `k=N window=N batchSize=N`; bỏ qua minUtility |

Chạy một thuật toán (ngưỡng tuyệt đối):

```bat
run.cmd baseline efim datasets/foodmart.txt results/local/efim 2403
run.cmd baseline eihi datasets/foodmart.txt results/local/eihi 2403 batches=4
run.cmd baseline fhmds datasets/DB_Utility.txt results/local/fhmds 30 k=5 window=2 batchSize=2
```

Benchmark (ngưỡng tính theo **% tổng utility**, minUtil = ceil(tổng × % / 100)):

```bat
run.cmd benchmark results/local/bench-foodmart datasets/foodmart.txt 0.01,0.02,0.05 sum-safe,ulb-miner,hui-miner,fhm,efim,imefim,eihi,hui-list-ins repeats=3 timeout=600 xmx=2g
run.cmd benchmark results/local/bench-foodmart-inc datasets/foodmart.txt 0.02 sum-safe,eihi,hui-list-ins,fhm,efim batches=4
```

Tùy chọn của benchmark: `repeats` (mặc định 3), `timeout` giây (600), `xmx` heap cho JVM con (2g), `seed` xáo thứ tự (20261112), `keepOutputs=true` để giữ file HUI (mặc định xóa sau khi lấy digest vì có thể rất lớn). Mọi tùy chọn khác (`batches`, `maxR`, `minsupp`, ...) được chuyển nguyên cho `RunBaseline`.

Kết quả trong thư mục output: `runs.csv` (mỗi lượt một dòng, trạng thái OK/TIMEOUT/OOM/ERROR), `summary.csv` (trung vị thời gian/bộ nhớ), `agreement.txt` (AGREE/DIFFER giữa các thuật toán `comparable=true`), `environment.txt` (JDK, OS, số CPU, SHA-256 input) và `logs/`.

Quy ước đo: thời gian là wall-clock quanh lời gọi thuật toán trong JVM con, gồm đọc input và ghi output, không gồm khởi động JVM và bước chuẩn bị file batch/prefix. Bộ nhớ là peak used heap lấy mẫu mỗi `sampleMs` (mặc định 5 ms) bằng `tools.PeakHeapSampler`, áp dụng như nhau cho mọi thuật toán; đây là xấp xỉ, không phải live-set chính xác. Baseline SPMF dùng ngưỡng `int`, nên minUtil phải ≤ 2.147.483.647. Với `batches>1`, input phải là một giao dịch trên mỗi dòng (không dòng trống/metadata).

## Menu chọn chức năng

Chạy `run.cmd` (PowerShell: `.\run.cmd`) **không kèm tham số** để mở menu đánh số: chọn số, rồi nhập từng tham số; nhấn Enter để giữ giá trị mặc định trong ngoặc vuông. Menu in lại lệnh tương đương (`> run.cmd ...`) để có thể chạy trực tiếp lần sau. `run.cmd menu` cũng mở menu; mọi lệnh dòng lệnh cũ vẫn dùng như trước.

## Lặp lại thực nghiệm của bài báo (Hình 16–27)

```bat
run.cmd paper results/local/paper timeout=120 xmx=4g
run.cmd plot results/local/paper
```

`paper` chạy các nhóm thí nghiệm của mục 6 trong paper SUM, mỗi cấu hình một JVM riêng; **mỗi điểm (mỗi lần cập nhật) có deadline `timeout` giây (mặc định 120 = 2 phút)**. Điểm vượt deadline được ghi `TIMEOUT` và không vẽ, giống cách paper bỏ trace của thuật toán không chạy xong. `plot` gọi `scripts/plot_paper_figures.py` (Python 3 + matplotlib) và ghi `results/local/paper/figures/fig16.png` … `fig27.png`.

| Nhóm (`parts=`) | Hình | Thuật toán | Trục x |
|---|---|---|---|
| `threshold` | 16 (thời gian), 17 (bộ nhớ) | ULB, SUM (SPMF), m-SUM, + SUM-Safe | Minimum utility |
| `items` | 18, 25 | Đếm item: RC ≥ 0 (W=150 và W=10/50/100/150), support ≥ 0.1, số item khác nhau | Số giao dịch |
| `incremental` | 19–20, 21–22, 23–24 | SUM, + SUM-Safe; FHM-Freq; EIHI; FHMDS, N-FHMDS | Số giao dịch sau mỗi lần cập nhật |
| `window` | 26, 27 | SUM, + SUM-Safe, m-SUM | W = 10, 50, 100, 150 |

Tùy chọn: `parts=…`, `datasets=accidents,chess,connect,mushroom`, `timeout` (giây/điểm), `xmx`, `W` (mặc định 150), `updates` (5), `minsupp` (0.1), `k` (top-k của FHMDS, 100), `fhmdsWindow` (2 batch/cửa sổ).

Các lựa chọn khi bài báo không ghi rõ, đã ghi trong `environment.txt` của mỗi lần chạy:

- Hình không có chú thích panel; thứ tự (a)–(d) được đọc từ trục x của Hình 19–24 là Accidents (≈36,4K giao dịch, nên Accidents được cắt còn 36.400 giao dịch đầu), Chess, Connect, Mushroom. Dải ngưỡng đọc từ trục x Hình 16–17: 500K–1000K, 400K–1000K, 16M–20M, 400K–1000K.
- Ngưỡng cố định cho Hình 19–27: Accidents 1.000K, Chess 700K, Connect 18M, Mushroom 500K. Mỗi lần cập nhật là 1/5 dữ liệu. SUM (SPMF), m-SUM, FHM-Freq, FHMDS chạy lại trên prefix tích lũy; SUM-Safe và EIHI giữ trạng thái qua các lần cập nhật.
- **m-SUM** ([src/algorithms/msum/AlgoMSUM.java](src/algorithms/msum/AlgoMSUM.java)) là bản dựng lại của nhóm theo mô tả mục 6.1 (paper không công bố code): lọc item có `RC = W − (N − lastTid) < 0`, tính lại TU, rồi gọi ULB-Miner nguyên vẹn của SPMF. Kết quả của nó phải trùng SUM-Safe ở cùng W; `agreement.txt` kiểm tra điều này cho Hình 16–17.

Kết quả: `fig16_17_threshold.csv`, `fig18_25_items.csv`, `fig19_24_incremental.csv`, `fig26_27_window.csv`, `agreement.txt`, `environment.txt`, `logs/`. Toàn bộ có thể mất vài giờ vì nhiều điểm chạy tới deadline; có thể chạy từng phần, ví dụ `run.cmd paper results/local/paper-chess parts=threshold datasets=chess`.

- **Chạy tiếp (resume):** chạy lại cùng lệnh với cùng thư mục output thì các cấu hình đã có trong CSV được giữ và bỏ qua; `resume=false` để chạy lại từ đầu.
- **SKIPPED:** Hình 16–17 chạy từ ngưỡng cao xuống thấp, Hình 26–27 theo W tăng dần. Khi một thuật toán đã TIMEOUT/OOM, các điểm khó hơn của nó được ghi `SKIPPED` (không chạy) thay vì chờ thêm deadline cho mỗi điểm. Hình 19–24: điểm cập nhật đầu tiên vượt deadline dừng cả chuỗi của thuật toán đó.

## Kết quả mong đợi

Demo ngưỡng 10: input `1 2 3:12:4 4 4`, oracle tìm {1,2,3}:12; source gốc bỏ sót; Safe tìm đúng. Demo thoát thành công khi bản sửa khớp oracle, đồng thời vẫn in MISMATCH của bản gốc.

Check: 9 ca cố định + 2.759 prefix từ 500 database, cả RU bật/tắt khớp itemset và utility; 5 input sai bị từ chối. Kiểm tra hữu hạn bổ trợ lập luận đúng, không chứng minh hiệu năng tổng quát.

Check còn kiểm tra riêng API giữ trạng thái: 7.036 snapshot từ 500 chuỗi ngẫu nhiên và 4 chuỗi cố định, xét fixed/paper và RU bật/tắt. Input bị xóa sau append; mine vẫn khớp vét cạn và chạy lại toàn prefix tại cùng ngưỡng. Khi chạy incremental, mỗi file phải chỉ chứa phần dữ liệu mới; các batch trong một lệnh dùng chung state trong RAM.

## Cấu trúc

```text
SUM-Safe/
  run.cmd                 Điểm chạy chung cho CMD / PowerShell
  sources.txt             Danh sách source cần biên dịch
  src/                    SUM local, SUM-Safe, oracle, runner và demo
  vendor/spmf/            Ba file source gốc từ SPMF, giữ package/copyright
  vendor/SOURCE.json      URL, ngày tải và SHA-256
  LICENSE_SPMF_GPL3.txt   Giấy phép SPMF
  datasets/               Mẫu, phản ví dụ, Foodmart và Mushroom dùng trong pilot
  docs/                   Ghi chú kỹ thuật và hướng dẫn viết báo cáo
  evidence/               Log / CSV / manifest đã kiểm chứng, có phân biệt ngày chạy
  scripts/                Pilot Python tùy chọn; demo và check không cần Python
  build/                  Tự sinh khi chạy, không đóng gói
  results/local/          Kết quả mỗi lần chạy, không tự đóng gói
  dist/                   ZIP tạo bằng lệnh pack
```

Sau khi có kết quả mới, chỉ chọn bằng chứng muốn nộp và chép vào evidence với ngày, cấu hình tương ứng, rồi chạy pack. Pack đóng gói theo danh sách cho phép; không lấy file cá nhân, .git, build hay log chưa chọn trong results/local. ZIP chứa đầy đủ source chính thức dùng demo, không phụ thuộc tmp hoặc thư mục bên ngoài. Thư mục report là tùy chọn đối với lệnh pack. Báo cáo đang chỉnh trực tiếp ở project LaTeX riêng; trước khi nộp, chép bản nguồn và PDF mới vào report hoặc gửi kèm báo cáo riêng theo yêu cầu thầy. Pack không tự lấy báo cáo từ ngoài SUM-Safe.

## Báo cáo và nguồn

- Đọc docs/REPORT_GUIDE.md để phân biệt nội dung paper, cài đặt, đóng góp và giới hạn.
- docs/INCREMENTAL_API.md mô tả API mới, ví dụ ba batch, ngưỡng động và kiểm chứng.
- docs/SUM_SAFE_JAVA.md giải thích code, lập luận, test và pilot. Phần thống kê ngày 21/10 là kết quả trước đây, không gán thành số liệu đo mới.
- Paper: Sra & Chand, DOI https://doi.org/10.1007/s41019-023-00229-4.
- Tài liệu SPMF: https://www.philippe-fournier-viger.com/spmf/ScentedMiner_utility.php.
- Source SPMF có bản quyền và GPL; giữ nguyên header. SUM-Safe là tên thử nghiệm, không tuyên bố là thuật toán mới đã được công bố.

Bộ này chứa chương trình và bằng chứng giữa kỳ. Trước khi nộp cần đồng bộ bản báo cáo hiện tại, nguồn code, tài liệu hướng dẫn và các kết quả được trích dẫn.
