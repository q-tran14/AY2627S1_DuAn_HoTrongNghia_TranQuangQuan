==========================================================================================
              SUM-SAFE: HIGH-UTILITY ITEMSET MINING ON INCREMENTAL DATASETS
==========================================================================================

Project:    Research and Development of Solutions for Mining High-Utility Itemsets from
            Incremental Datasets
Students:   Trần Quang Quân (520H0569), Hồ Trọng Nghĩa (520K0163)
Supervisor: Dr. Nguyễn Chí Thiện
Course:     IT Project, Faculty of Information Technology, Ton Duc Thang University,
            semester 1, 2026–2027
Stack:      Java SE 25 (no external libraries), Python 3 + matplotlib for plots

##########################################################################################
  ENGLISH
##########################################################################################

BACKGROUND
----------

The project starts from SUM, an algorithm by Sra and Chand (2024) [1] that mines
high-utility itemsets (HUIs) from data arriving in batches, so the whole database does not
have to be mined again after every update. While running the SUM implementation shipped
with SPMF, we found that it misses some HUIs. The smallest case is a single transaction
1 2 3:12:4 4 4 with minUtil = 10: the itemset {1, 2, 3} has utility 12, but SUM never
outputs it. SUM only extends itemsets that already reach the threshold, and {1, 2} has
utility 8, so the search stops there.

We rewrote the algorithm and called the result SUM-Safe. In the first half of the semester
we used it to rerun the experiments of the SUM paper. In the second half, following our
supervisor's advice, we swapped the components of SUM-Safe one at a time (item order,
search strategy, pruning steps, data structure) to see how much each one matters, and
compared its speed with IM-HUI [2], an incremental algorithm published in 2025, and with
EIHI [3].

INSTALLATION
------------

You only need JDK 25 (a JDK, not a JRE). There is no Maven or Gradle build and no
third-party library. Python 3 with matplotlib is needed only to redraw the figures.

    git clone https://github.com/q-tran14/AY2627S1_DuAn_HoTrongNghia_TranQuangQuan.git
    cd AY2627S1_DuAn_HoTrongNghia_TranQuangQuan
    .\run.cmd demo

run.cmd compiles every file listed in sources.txt into build/classes before each run. It
looks for a JDK in SUM_JDK, then JAVA_HOME, then PATH, then the JDK bundled with the VS
Code Java extension. If none is found, point SUM_JDK to your JDK folder:

    $env:SUM_JDK = "C:\Program Files\Eclipse Adoptium\jdk-25"

In CMD, type run.cmd instead of .\run.cmd.

USAGE
-----

Running .\run.cmd with no arguments opens a numbered menu. Pick a number, type the
parameters, and press Enter to keep a default. The menu also prints the equivalent command
so you can type it directly next time. .\run.cmd help prints the full syntax of every
command.

Correctness checks

    .\run.cmd demo 10          # original SUM, SUM-Safe and the oracle on the {1, 2, 3} counterexample
    .\run.cmd check            # every SUM-Safe variant and IM-HUI against the oracle
    .\run.cmd original-check   # reproduces the known SUM mismatches; exit code 1 is expected

Run one algorithm on one file

    .\run.cmd run safe datasets/DB_Utility.txt results/local/out.txt 30 10
    .\run.cmd baseline efim datasets/foodmart.txt results/local/efim 2403
    .\run.cmd baseline sum-safe datasets/chess_utility_spmf.txt results/local/chess 600000 order=id search=bfs

Algorithms available through baseline: sum-safe, sum-safe-map, sum-original, m-sum,
im-hui, ulb-miner, hui-miner, fhm, efim, imefim, eihi, hui-list-ins, fhm-freq, fhmds,
fhmds-naive.

sum-safe takes extra options to swap components:

  Option  | Values                     | Meaning
  --------+----------------------------+-----------------------------------------------------
  order   | twu (default), id, utility | Item order
  search  | dfs (default), bfs         | Search strategy
  twu     | true, false                | TWU filter on/off
  pruning | true, false                | Remaining-utility pruning on/off
  batches | integer                    | Split the file into N batches and mine incrementally

Input files use the SPMF format, one transaction per line:
item1 item2 ...:transaction_utility:util1 util2 ..., for example 1 2 3:12:4 4 4.

Reproducing the experiments

    # Midterm: the experiments of the SUM paper (Figs. 16-27)
    .\run.cmd paper results/local/paper-30s timeout=30 xmx=4g
    .\run.cmd plot results/local/paper-30s
    
    # Final: component study and comparison with IM-HUI and EIHI
    .\run.cmd components results/local/reproduce-study repeats=3 timeout=60 updates=5 xmx=4g
    .\run.cmd plot-components results/local/reproduce-study

components also accepts parts=components,incremental and
datasets=chess,mushroom,foodmart,connect. Thresholds per dataset are set in DATASETS in
ComponentStudy.java (src/experiments/ComponentStudy.java). Each measurement runs in its
own JVM; a point over the time limit is recorded as TIMEOUT and not plotted. Rerunning the
same command on the same folder skips the points that are already done. Times on another
machine will differ a little, but the set of HUIs must be identical.

RESULTS
-------

All numbers are medians of 3 runs, each in its own JVM with a 4 GB heap and a 60-second
limit, on a Ryzen 7 7800X3D with JDK 25.

Datasets and thresholds (all files are in datasets/, taken from the SPMF dataset page):

  Dataset  | Type   | Transactions | Items | minUtil, component study | minUtil, incremental
  ---------+--------+--------------+-------+--------------------------+---------------------
  Chess    | dense  |        3,196 |    75 | 500K / 600K / 700K       |                 600K
  Mushroom | dense  |        8,124 |   119 | 350K / 400K / 500K       |                 400K
  Foodmart | sparse |        4,141 | 1,559 | 1,202 / 2,403 / 6,006    |                2,403
  Connect  | dense  |       67,557 |   129 | 16M / 17M / 18M          |                  18M

Correctness. SUM-Safe and IM-HUI match a brute-force oracle on 2,759 random database
prefixes and 7,036 incremental snapshots. On the real datasets, all SUM-Safe variants,
IM-HUI and EIHI return exactly the same set of HUIs at every dataset and threshold
(SHA-256 digests in components_agreement.txt and incremental_agreement.txt). The original
SUM (sum-original) is left out of this check on purpose, since it is the version that
misses HUIs; .\run.cmd original-check reproduces its misses on small inputs.

Swapping components. Item order matters most: on Chess, sorting items by ascending TWU is
up to 51 times faster than sorting by ID. Remaining-utility (RU) pruning is required on
dense data; without it, Chess, Mushroom and Connect do not finish within 60 seconds. BFS
is about as fast as DFS but uses up to 5.6 times more memory. The TWU filter adds almost
nothing once RU pruning is on.

[Hình / Figure: Time when one component is replaced ->
results/local/components/figures/comp_slowdown.png]

Comparison with IM-HUI (2025) and EIHI (2015). Total time over 5 batches, in seconds:

  Dataset           |    minUtil | SUM-Safe | IM-HUI |  EIHI
  ------------------+------------+----------+--------+------
  Chess (dense)     |    600,000 |     0.56 |   3.41 | 14.77
  Mushroom (dense)  |    400,000 |     0.61 |   2.14 |  2.21
  Connect (dense)   | 18,000,000 |     2.49 |  19.76 | 50.08
  Foodmart (sparse) |      2,403 |     3.43 |   0.38 |  0.49

SUM-Safe wins on dense data but is about 9 times slower on Foodmart. Foodmart has more
than 1,500 items and most pairs of them never appear together. IM-HUI and EIHI skip those
pairs with an EUCS table; SUM-Safe has none, so it tries tens of millions of empty joins.
Adding EUCS is the obvious next step.

[Hình / Figure: Incremental comparison -> results/local/components/figures/inc_total.png]

The full analysis (in Vietnamese) is in docs/FINAL_STUDY.md.

LIMITATIONS
-----------

  - IM-HUI is our own re-implementation, since the authors did not publish code. Points
    the paper leaves open are documented in the Javadoc of AlgoIMHUI.
  - Other incremental algorithms from 2025 (iHUIM, CHUPM-Stream, ...) have no open full
    text or code, so they are not compared.
  - All measurements come from one machine. Memory is the peak heap sampled every 5 ms, so
    it is an approximation, measured the same way for every algorithm.
  - SUM-Safe keeps the whole history in RAM and cannot yet save a session to disk.

PROJECT STRUCTURE
-----------------

    .
    ├── run.cmd              Entry point: compiles, then starts StudyCLI
    ├── sources.txt          Java files to compile
    ├── src/
    │   ├── algorithms/      Algorithms written by the team ("server" classes)
    │   │   ├── sum/         AlgoSUMSafe, AlgoSUMSafeMap (midterm version); AlgoScentedUtilityMiner
    │   │   │                and ResidueMap are the original SUM copied from SPMF (GPL header kept)
    │   │   ├── imhui/       AlgoIMHUI, re-implemented from the paper's pseudocode
    │   │   └── msum/        AlgoMSUM, the m-SUM variant described in the SUM paper
    │   ├── experiments/     Experiment programs ("client" classes) and the StudyCLI menu
    │   └── tools/           Peak-memory sampler
    ├── vendor/spmf/         Baselines copied unchanged from SPMF (see vendor/BASELINES.json)
    ├── datasets/            Chess, Mushroom, Connect, Accidents, Foodmart and counterexamples
    ├── scripts/             Python plotting scripts
    ├── docs/                Technical notes and result analysis (Vietnamese)
    ├── evidence/            Checked logs and tables, by run date
    └── results/local/       Results of the runs (CSV, figures)

As the course requires, each algorithm is a "server" class in src/algorithms/, each
experiment is a "client" class in src/experiments/, and methods and fields are documented
with Javadoc. Baselines in vendor/spmf/ keep their original source.

Further documentation (in Vietnamese):

  - docs/SUM_SAFE_JAVA.md: how SUM-Safe works and why it does not miss HUIs.
  - docs/INCREMENTAL_API.md: the batch API and how thresholds are updated.
  - docs/FINAL_STUDY.md: results and discussion of the final-term study.
  - docs/FILE_LAYOUT.md: history of the folder reorganisation.

##########################################################################################
  TIẾNG VIỆT
##########################################################################################

BỐI CẢNH
--------

Đề tài bắt đầu từ SUM, thuật toán của Sra và Chand (2024) [1]. SUM khai thác tập mục lợi
ích cao (HUI) trên dữ liệu đến theo từng đợt, để không phải chạy lại trên toàn bộ dữ liệu
mỗi lần có đợt mới. Khi chạy bản cài đặt SUM trong SPMF, nhóm phát hiện nó bỏ sót một số
HUI. Ca nhỏ nhất chỉ có một giao dịch 1 2 3:12:4 4 4 với minUtil = 10: bộ {1, 2, 3} có
utility 12 nhưng SUM không xuất ra. SUM chỉ mở rộng những itemset đã đạt ngưỡng, mà cặp
{1, 2} mới có 8 nên việc tìm kiếm dừng luôn ở đó.

Nhóm viết lại thuật toán và đặt tên là SUM-Safe. Giữa kỳ, nhóm dùng nó để chạy lại các
thực nghiệm trong bài báo SUM. Cuối kỳ, theo gợi ý của thầy, nhóm thay lần lượt từng thành
phần của SUM-Safe (thứ tự item, cách duyệt, các bước cắt nhánh, cấu trúc dữ liệu) để xem
mỗi thành phần quan trọng tới đâu, và so tốc độ với IM-HUI [2], một thuật toán tăng dần
công bố năm 2025, và với EIHI [3].

CÀI ĐẶT
-------

Chỉ cần JDK 25 (bản JDK, không phải JRE). Dự án không dùng Maven, Gradle hay thư viện
ngoài. Python 3 và matplotlib chỉ cần khi muốn vẽ lại hình.

    git clone https://github.com/q-tran14/AY2627S1_DuAn_HoTrongNghia_TranQuangQuan.git
    cd AY2627S1_DuAn_HoTrongNghia_TranQuangQuan
    .\run.cmd demo

run.cmd tự biên dịch các file trong sources.txt vào build/classes trước mỗi lần chạy. Nó
tìm JDK theo thứ tự: SUM_JDK, JAVA_HOME, PATH, rồi JDK đi kèm extension Java của VS Code.
Nếu báo không tìm thấy, đặt SUM_JDK trỏ tới thư mục JDK trên máy bạn:

    $env:SUM_JDK = "C:\Program Files\Eclipse Adoptium\jdk-25"

Trong CMD thì gõ run.cmd thay cho .\run.cmd.

SỬ DỤNG
-------

Chạy .\run.cmd không kèm tham số sẽ mở menu đánh số. Chọn số, nhập tham số, nhấn Enter để
giữ giá trị mặc định. Menu cũng in ra lệnh tương đương để lần sau gõ thẳng.

    .\run.cmd demo 10          # SUM gốc, SUM-Safe và oracle trên phản ví dụ {1, 2, 3}
    .\run.cmd check            # so mọi biến thể SUM-Safe và IM-HUI với oracle
    .\run.cmd original-check   # tái hiện các lỗi của SUM gốc; exit 1 là bình thường
    
    .\run.cmd baseline sum-safe datasets/chess_utility_spmf.txt results/local/chess 600000 order=id search=bfs
    
    .\run.cmd paper results/local/paper-30s timeout=30 xmx=4g                                   # thực nghiệm giữa kỳ
    .\run.cmd components results/local/reproduce-study repeats=3 timeout=60 updates=5 xmx=4g    # thực nghiệm cuối kỳ
    .\run.cmd plot-components results/local/reproduce-study

Danh sách thuật toán, các tùy chọn của sum-safe (order, search, twu, pruning, batches) và
định dạng dữ liệu vào giống như phần tiếng Anh. Xem đầy đủ cú pháp bằng .\run.cmd help.

KẾT QUẢ
-------

Số liệu là trung vị của 3 lần chạy, mỗi lần một JVM riêng, heap 4 GB, giới hạn 60 giây,
trên máy Ryzen 7 7800X3D với JDK 25.

Dữ liệu và ngưỡng (mọi file nằm sẵn trong datasets/, lấy từ trang dữ liệu của SPMF):

  Dataset  | Loại | Số giao dịch | Số item | minUtil, thay component | minUtil, tăng dần
  ---------+------+--------------+---------+-------------------------+------------------
  Chess    | dày  |        3.196 |      75 | 500K / 600K / 700K      |              600K
  Mushroom | dày  |        8.124 |     119 | 350K / 400K / 500K      |              400K
  Foodmart | thưa |        4.141 |   1.559 | 1.202 / 2.403 / 6.006   |             2.403
  Connect  | dày  |       67.557 |     129 | 16M / 17M / 18M         |               18M

Tính đúng. SUM-Safe và IM-HUI khớp với thuật toán vét cạn (oracle) trên 2.759 prefix dữ
liệu ngẫu nhiên và 7.036 snapshot tăng dần. Trên dữ liệu thật, mọi biến thể SUM-Safe,
IM-HUI và EIHI đều ra đúng một tập HUI ở mọi dataset và ngưỡng (mã SHA-256 ghi trong
components_agreement.txt và incremental_agreement.txt). SUM gốc (sum-original) cố ý không
nằm trong phép so này vì đó chính là bản bỏ sót HUI; lệnh .\run.cmd original-check tái
hiện các lỗi của nó trên dữ liệu nhỏ.

Thay từng thành phần. Thứ tự item ảnh hưởng nhiều nhất: trên Chess, sắp item theo TWU tăng
dần nhanh hơn sắp theo ID tới 51 lần. Cắt nhánh bằng remaining utility (RU) là bắt buộc
với dữ liệu dày; tắt đi thì Chess, Mushroom và Connect không chạy xong trong 60 giây. BFS
nhanh ngang DFS nhưng tốn bộ nhớ gấp tới 5,6 lần. Lọc TWU gần như không giúp thêm gì khi
đã có RU.

So với IM-HUI (2025) và EIHI (2015). Tổng thời gian 5 đợt, tính bằng giây:

  Dataset         |    minUtil | SUM-Safe | IM-HUI |  EIHI
  ----------------+------------+----------+--------+------
  Chess (dày)     |    600.000 |     0,56 |   3,41 | 14,77
  Mushroom (dày)  |    400.000 |     0,61 |   2,14 |  2,21
  Connect (dày)   | 18.000.000 |     2,49 |  19,76 | 50,08
  Foodmart (thưa) |      2.403 |     3,43 |   0,38 |  0,49

SUM-Safe nhanh hơn trên dữ liệu dày nhưng chậm hơn khoảng 9 lần trên Foodmart. Foodmart có
hơn 1.500 item và phần lớn các cặp item không bao giờ đi cùng nhau. IM-HUI và EIHI bỏ qua
những cặp này nhờ bảng EUCS; SUM-Safe không có bảng này nên phải thử hàng chục triệu phép
ghép rỗng. Thêm EUCS là việc nên làm tiếp theo.

Hình minh họa nằm ở mục Results của phần tiếng Anh. Phân tích đầy đủ xem
docs/FINAL_STUDY.md.

HẠN CHẾ
-------

  - IM-HUI do nhóm tự cài lại vì tác giả không công bố mã nguồn. Những chỗ bài báo không
    nói rõ được ghi trong Javadoc của AlgoIMHUI.
  - Các thuật toán tăng dần khác từ năm 2025 (iHUIM, CHUPM-Stream...) không có bản toàn
    văn hay mã nguồn công khai, nên chưa so được.
  - Mọi số liệu đo trên một máy. Bộ nhớ là heap đỉnh lấy mẫu mỗi 5 ms, chỉ là xấp xỉ,
    nhưng đo giống nhau cho mọi thuật toán.
  - SUM-Safe giữ toàn bộ lịch sử trong RAM và chưa lưu được phiên làm việc ra đĩa.

CẤU TRÚC THƯ MỤC
----------------

Giống sơ đồ ở phần tiếng Anh. Theo yêu cầu của môn học, mỗi thuật toán là một lớp "server"
trong src/algorithms/, mỗi thực nghiệm là một lớp "client" trong src/experiments/, và
phương thức, thuộc tính được ghi chú bằng Javadoc. Các thuật toán baseline trong
vendor/spmf/ được giữ nguyên source gốc. Riêng SUM gốc (AlgoScentedUtilityMiner,
ResidueMap) nằm trong src/algorithms/sum/ để tiện so sánh, nhưng là mã chép từ SPMF và giữ
nguyên header GPL.

Tài liệu thêm:

  - docs/FINAL_STUDY.md: kết quả và diễn giải phần cuối kỳ.
  - docs/SUM_SAFE_JAVA.md: cách SUM-Safe hoạt động và lập luận vì sao nó không bỏ sót HUI.
  - docs/INCREMENTAL_API.md: API nhận dữ liệu theo đợt và cách cập nhật ngưỡng.
  - docs/FILE_LAYOUT.md: lịch sử sắp xếp lại thư mục.

##########################################################################################
  REFERENCES
##########################################################################################

  1. P. Sra, S. Chand. A Reinduction-Based Approach for Efficient High Utility Itemset
     Mining from Incremental Datasets. Data Science and Engineering 9:73–87, 2024. DOI:
     https://doi.org/10.1007/s41019-023-00229-4 (SUM)
  2. S. R. Meruva, B. Venkateswarlu. Dynamic Association Mining Techniques for the Faster
     Extraction of High Utility Itemsets from Incremental Databases. Engineering,
     Technology & Applied Science Research 15(1):19396–19400, 2025. DOI:
     https://doi.org/10.48084/etasr.9295 (IM-HUI)
  3. P. Fournier-Viger, J. C.-W. Lin, T. Gueniche, P. Barhate. Efficient Incremental High
     Utility Itemset Mining. ASE BigData & SocialInformatics, 2015. (EIHI)
  4. P. Fournier-Viger et al. SPMF: an open-source data mining library.
     https://www.philippe-fournier-viger.com/spmf/

##########################################################################################
  LICENSE
##########################################################################################

The code in vendor/spmf/, together with src/algorithms/sum/AlgoScentedUtilityMiner.java
and src/algorithms/sum/ResidueMap.java (the original SUM), comes from the SPMF library and
is distributed under GPL v3 (LICENSE_SPMF_GPL3.txt); its copyright headers are kept
unchanged. The team's own code has no separate license yet; since it is compiled together
with GPL v3 code, the GPL terms may extend to it when the repository is distributed.
SUM-Safe is the name we gave our corrected version in this project, not a published
algorithm.

Mã nguồn trong vendor/spmf/ cùng hai file SUM gốc
src/algorithms/sum/AlgoScentedUtilityMiner.java và ResidueMap.java thuộc thư viện SPMF,
phát hành theo GPL v3; header bản quyền được giữ nguyên. Phần mã nhóm tự viết chưa gắn
giấy phép riêng; vì được biên dịch chung với mã GPL v3, các điều khoản GPL có thể áp dụng
cho cả phần này khi phân phối repo. SUM-Safe là tên nhóm đặt cho bản sửa trong dự án này,
không phải thuật toán đã được công bố.
