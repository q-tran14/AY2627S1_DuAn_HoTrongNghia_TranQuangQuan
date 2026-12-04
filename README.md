# SUM-Safe

**Đề tài:** Research and Development of Solutions for Mining High-Utility Itemsets from Incremental Datasets

**Sinh viên:** Hồ Trọng Nghĩa (520K0163), Trần Quang Quân (520H0569)

**GVHD:** TS. Nguyễn Chí Thiện

Mã nguồn phục vụ báo cáo cuối kỳ: đánh giá các thành phần của SUM-Safe và so sánh với IM-HUI, EIHI trên dữ liệu tăng dần.

## Môi trường

- JDK 25 để biên dịch và chạy Java.
- Python 3 và Matplotlib để tổng hợp số liệu, vẽ biểu đồ.

## Phản ví dụ và kiểm chứng tính đúng đắn

Mở PowerShell tại thư mục gốc repository và chạy:

```powershell
.\run.cmd demo 10
.\run.cmd original-check
.\run.cmd check
```

- **`demo [minUtility]`**: đối chiếu SUM gốc, SUM-Safe và đáp án vét cạn trên phản ví dụ `datasets/counterexamples/triple-only-high.txt`. `minUtility` là số nguyên dương, mặc định `10`; `maxR` cố định là `10`. Với giao dịch `1 2 3:12:4 4 4` và ngưỡng `10`, bộ ba có utility `12`: SUM gốc bỏ sót, SUM-Safe phải trả về `1 2 3 #UTIL: 12` và báo `PASS`. Kết quả lưu tại `results/local/demo/`.
- **`original-check`**: không có tham số; kiểm tra SUM gốc trên các ca phản ví dụ, gồm bỏ sót bộ ba, utility singleton và relevance. Báo cáo nằm tại `results/local/checks/report.txt`. Các dòng `FAIL` và mã thoát `1` là kết quả dự kiến khi tái hiện sai khác của SUM gốc.
- **`check`**: không có tham số; kiểm tra các biến thể SUM-Safe và IM-HUI với oracle vét cạn, sau đó kiểm tra cập nhật giữ trạng thái qua nhiều batch. Chương trình đối chiếu cả tập itemset và utility, gồm ca cố định, dữ liệu ngẫu nhiên, ngưỡng động và dữ liệu lỗi; kết quả mong đợi là `PASS`. Mỗi lần chạy tạo báo cáo `report.txt` trong các thư mục `build/safe-checks-<mã_tự_sinh>/` và `build/incremental-checks-<mã_tự_sinh>/`; đường dẫn cụ thể được in sau dòng `Working files:`. Nếu chỉ cần kiểm tra cập nhật tăng dần, dùng `.\run.cmd incremental-check`.

Phần lập luận tính đúng đắn xem [docs/SUM_SAFE_JAVA.md](docs/SUM_SAFE_JAVA.md), mục “Vì sao không bỏ sót theo đặc tả này?”: đường sinh duy nhất, bất biến utility và cận trên TWU/remaining utility với utility không âm. Quy tắc cập nhật trạng thái và ngưỡng được mô tả trong [docs/INCREMENTAL_API.md](docs/INCREMENTAL_API.md). Kết quả `PASS` là bằng chứng kiểm chứng trên các ca đã chạy, bổ trợ cho lập luận toán học.

## Thực nghiệm và biểu đồ cuối kỳ

Mở PowerShell tại thư mục gốc repository, nơi chứa `run.cmd`, `src/` và `datasets/`. Chạy thực nghiệm, sau đó tổng hợp số liệu và vẽ hình:

```powershell
.\run.cmd components results/local/reproduce-study repeats=3 timeout=60 updates=5 xmx=4g
.\run.cmd plot-components results/local/reproduce-study
```

Trong CMD, dùng `run.cmd` thay cho `.\run.cmd`. Script tự biên dịch source trong `sources.txt` trước khi chạy; không cần biên dịch riêng trong IDE. Nếu không tìm thấy JDK, đặt `SUM_JDK` hoặc `JAVA_HOME` trỏ tới thư mục JDK 25.

Lệnh đầu chạy [ComponentStudy.java](src/experiments/ComponentStudy.java), gồm đánh giá từng thành phần của SUM-Safe và so sánh SUM-Safe với IM-HUI, EIHI trên dữ liệu tăng dần. Lệnh sau chạy [plot_component_study.py](scripts/plot_component_study.py), đọc kết quả đã có để tạo bảng tổng hợp và hình.

### Tham số thực nghiệm

Cú pháp: `.\run.cmd components <thư_mục_kết_quả> [tên=giá_trị ...]`.

| Tham số | Ý nghĩa | Mặc định |
|---|---|---|
| `<thư_mục_kết_quả>` | Bắt buộc; nơi lưu CSV, log và hình. Nên dùng thư mục mới để giữ nguyên số liệu cũ. | Không có |
| `parts` | `components`: đánh giá thành phần; `incremental`: so sánh trên dữ liệu tăng dần; có thể chọn cả hai, ngăn bằng dấu phẩy. | `components,incremental` |
| `datasets` | Các bộ dữ liệu cần chạy, ngăn bằng dấu phẩy. | `chess,mushroom,foodmart,connect` |
| `repeats` | Số lần lặp cho mỗi cấu hình. | `3` |
| `timeout` | Giới hạn thời gian tính bằng giây cho mỗi lượt đo; phần tăng dần áp dụng theo từng đợt cập nhật. | `60` |
| `updates` | Số đợt chia dữ liệu trong phần tăng dần. | `5` |
| `xmx` | Giới hạn heap của mỗi JVM đo thực nghiệm; ví dụ `2g`, `4g`. | `4g` |

Các tham số dạng `tên=giá_trị` đều có thể bỏ qua để dùng mặc định. `repeats`, `timeout` và `updates` phải là số nguyên dương. Ngưỡng utility theo từng bộ dữ liệu được khai báo trong `DATASETS` của `ComponentStudy.java`.

Ví dụ chỉ so sánh trên dữ liệu tăng dần với Chess và Foodmart:

```powershell
.\run.cmd components results/local/incremental-study parts=incremental "datasets=chess,foodmart" repeats=3 updates=5 timeout=60 xmx=4g
.\run.cmd plot-components results/local/incremental-study
```

Lệnh vẽ hình nhận một tham số là thư mục chứa CSV từ lần thực nghiệm tương ứng; nếu bỏ qua, chương trình đọc `results/local/components/`.

## Kết quả đầu ra

Trong thư mục kết quả đã chọn:

- `components.csv`, `incremental.csv`: số liệu thực nghiệm về thời gian, bộ nhớ và các cấu hình.
- `components_summary.csv`, `incremental_summary.csv`: bảng tổng hợp do script Python tạo.
- `figures/`: biểu đồ phục vụ báo cáo cuối kỳ.
- `components_agreement.txt`, `incremental_agreement.txt`: đối chiếu kết quả giữa các biến thể, thuật toán.
- `environment.txt`: môi trường và cấu hình của lần chạy.

Số liệu và hình đã lưu nằm tại `results/local/components/`. Diễn giải thực nghiệm xem [docs/FINAL_STUDY.md](docs/FINAL_STUDY.md). Thời gian và bộ nhớ khi chạy lại có thể thay đổi theo máy; các lượt vượt giới hạn được ghi nhận là `TIMEOUT`.
