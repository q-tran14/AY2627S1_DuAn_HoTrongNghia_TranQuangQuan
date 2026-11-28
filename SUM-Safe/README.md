# SUM-Safe

**Đề tài:** Research and Development of Solutions for Mining High-Utility Itemsets from Incremental Datasets

**Sinh viên:** Hồ Trọng Nghĩa (520K0163), Trần Quang Quân (520H0569). **GVHD:** TS. Nguyễn Chí Thiện

Dự án dựa trên thuật toán **SUM** (Sra & Chand, 2024). Bản SUM gốc trong SPMF có thể bỏ sót HUI. Nhóm viết **SUM-Safe** để sửa lỗi này, rồi:

- **Giữa kỳ:** lặp lại thực nghiệm của bài báo (Hình 16–27).
- **Cuối kỳ:** thay từng component của SUM-Safe để xem component nào quan trọng, và so sánh với IM-HUI (2025) trên dữ liệu tăng dần.

## Yêu cầu

- **JDK 25**. Không cần Maven hay thư viện ngoài.
- **Python 3 + matplotlib**: chỉ cần khi vẽ hình.

Nếu `run.cmd` không tìm thấy JDK, đặt biến `SUM_JDK` trỏ tới thư mục JDK:

```bat
set "SUM_JDK=C:\duong\dan\toi\jdk-25"
```

## Cách chạy

Mở CMD trong thư mục `SUM-Safe`, rồi chạy `run.cmd` **không kèm tham số** để mở menu. Chọn số, nhập tham số; nhấn Enter để giữ giá trị mặc định. Trong PowerShell, gõ `.\run.cmd`.

| Mục | Lệnh | Làm gì |
|---|---|---|
| 1 | `run.cmd demo` | Ví dụ SUM gốc bỏ sót HUI, SUM-Safe tìm đúng |
| 2 | `run.cmd check` | Kiểm tra SUM-Safe và IM-HUI với đáp án vét cạn |
| 3 | `run.cmd incremental-demo` | Thêm 3 đợt dữ liệu, ngưỡng tăng dần |
| 4 | `run.cmd original-check` | Tái hiện lỗi của SUM gốc (exit 1 là bình thường) |
| 5 | `run.cmd run safe <input> <output> <minUtil> <maxR>` | Chạy SUM-Safe trên một file |
| 6 | `run.cmd baseline <thuật toán> <input> <outDir> <minUtil>` | Chạy một thuật toán bất kỳ |
| 7 | `run.cmd benchmark ...` | Chạy nhiều thuật toán × nhiều ngưỡng |
| 8–9 | `run.cmd paper` / `run.cmd plot` | Thực nghiệm giữa kỳ (giống bài báo) và vẽ hình |
| 12–13 | `run.cmd components` / `run.cmd plot-components` | Thực nghiệm cuối kỳ và vẽ hình |
| 10 | `run.cmd pack` | Đóng gói `dist/SUM-Safe.zip` |
| 11 | `run.cmd help` | Xem cú pháp đầy đủ |

Ví dụ:

```bat
run.cmd run safe datasets/DB_Utility.txt results/local/out.txt 30 10 true true
run.cmd baseline efim datasets/foodmart.txt results/local/efim 2403
```

**Thuật toán có thể chạy:** `sum-safe`, `sum-safe-map`, `sum-original`, `m-sum`, `im-hui`, `ulb-miner`, `hui-miner`, `fhm`, `efim`, `imefim`, `eihi`, `hui-list-ins`, `fhm-freq`, `fhmds`, `fhmds-naive`.

**Tùy chọn của `sum-safe`:**

| Tùy chọn | Ý nghĩa |
|---|---|
| `order=twu\|id\|utility` | Thứ tự item |
| `search=dfs\|bfs` | Cách duyệt |
| `twu=false` | Tắt lọc TWU |
| `pruning=false` | Tắt cắt nhánh RU |
| `relevance=false` | Tắt lọc item theo maxR/RC; kết quả là HUI trên toàn bộ item |
| `batches=N` | Chia dữ liệu thành N đợt |

Với lệnh một file, hai cờ cuối lần lượt là RU pruning và RC: `run.cmd run safe input output minUtility maxR true false` giữ RU và tắt RC. Với `baseline`, dùng `relevance=false` để làm tương tự. Khi tắt RC, `maxR` không còn giới hạn item được xét và output có thể khác chế độ RC bật.

**Dữ liệu vào** theo định dạng SPMF, mỗi dòng một giao dịch: `item1 item2 ...:tổngUtility:util1 util2 ...`

## Thực nghiệm

**Giữa kỳ, lặp lại bài báo:**

```bat
run.cmd paper results/local/paper timeout=120 xmx=4g
run.cmd plot results/local/paper
```

Hình được ghi vào `results/local/paper/figures/fig16.png` … `fig27.png`.

**Cuối kỳ, thay component và so sánh với IM-HUI:**

```bat
run.cmd components results/local/components repeats=3 timeout=60 updates=5
run.cmd plot-components results/local/components
```

Hình được ghi vào `results/local/components/figures/`. Kết quả và diễn giải nằm trong [docs/FINAL_STUDY.md](docs/FINAL_STUDY.md).

Mỗi lần chạy dùng một JVM riêng và có deadline. Điểm vượt deadline được ghi `TIMEOUT` và không vẽ. Chạy lại cùng lệnh thì phần đã xong được bỏ qua.

## Kết quả chính

- **Thực nghiệm cuối kỳ:** mọi biến thể đều ra cùng tập HUI. Đổi component chỉ thay đổi tốc độ và bộ nhớ.
- **Thứ tự item** ảnh hưởng nhiều nhất. Trên Chess, thứ tự TWU nhanh hơn thứ tự ID khoảng 50 lần.
- **Cắt nhánh RU** bắt buộc với dữ liệu dense. Không có RU thì không chạy xong.
- **BFS** nhanh ngang DFS nhưng tốn bộ nhớ gấp tối đa 5,6 lần.
- **So với IM-HUI (2025):**
  - Trên Chess, Mushroom và Connect (dense), SUM-Safe nhanh hơn 3–8 lần.
  - Trên Foodmart (sparse), SUM-Safe chậm hơn khoảng 9 lần vì thiếu EUCS.

## Cấu trúc thư mục

```text
SUM-Safe/
  run.cmd          Điểm chạy chung (biên dịch + chạy)
  src/algorithms/  Thuật toán (server): SUM-Safe, m-SUM, IM-HUI
  src/experiments/ Thực nghiệm (client)
  vendor/spmf/     Baseline SPMF, giữ nguyên source
  datasets/        Dữ liệu SPMF (Chess, Mushroom, Connect, Accidents, Foodmart, ...)
  scripts/         Script Python vẽ hình
  docs/            Ghi chú cho báo cáo
  results/local/   Kết quả chạy (không đưa lên git)
```

## Tài liệu

- [docs/FINAL_STUDY.md](docs/FINAL_STUDY.md): kết quả cuối kỳ.
- [docs/SUM_SAFE_JAVA.md](docs/SUM_SAFE_JAVA.md): giải thích code SUM-Safe.
- [docs/INCREMENTAL_API.md](docs/INCREMENTAL_API.md): API dữ liệu tăng dần.
- [docs/REPORT_GUIDE.md](docs/REPORT_GUIDE.md): hướng dẫn viết báo cáo.

## Nguồn

- **SUM:** Sra & Chand, *Data Science and Engineering*, 2024. DOI [10.1007/s41019-023-00229-4](https://doi.org/10.1007/s41019-023-00229-4).
- **IM-HUI:** Meruva & Venkateswarlu, *ETASR* 15(1), 2025. DOI 10.48084/etasr.9295. Nhóm tự cài lại từ mã giả.
- **SPMF:** <https://www.philippe-fournier-viger.com/spmf/>. Source có bản quyền, theo giấy phép GPL v3 (`LICENSE_SPMF_GPL3.txt`).
