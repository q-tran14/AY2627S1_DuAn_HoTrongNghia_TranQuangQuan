# Cuối kỳ: thay component của SUM-Safe và so sánh với thuật toán incremental mới

Ghi chú cho người viết báo cáo. Số liệu lấy từ `results/local/components/` (chạy bằng `run.cmd components results/local/components repeats=3 timeout=60 updates=5`). Mỗi điểm là **trung vị của 3 lần chạy**, mỗi lần một JVM riêng, heap 4 GB, deadline 60 giây. Máy: Ryzen 7 7800X3D, 31 GB RAM, JDK 25.

Hình nằm ở `results/local/components/figures/`; bảng đầy đủ ở `components_summary.csv` và `incremental_summary.csv`. Vẽ lại bằng `run.cmd plot-components results/local/components`.

## 1. Thay component (Hướng dẫn số 2)

Mỗi biến thể chỉ thay **một** component so với SUM-Safe mặc định (DFS, thứ tự item theo TWU tăng dần, cắt nhánh TWU + RU, danh sách bằng mảng). Riêng `map-id` (bản giữa kỳ, HashMap + BitSet) được so với `order-id` vì hai bản cùng thứ tự ID, chỉ khác cấu trúc dữ liệu. Mọi biến thể chạy không có cửa sổ reinduction (maxR không giới hạn) để giải cùng bài toán HUI.

**Kiểm chứng:** cả 24 tổ hợp (3 thứ tự × DFS/BFS × TWU bật/tắt × RU bật/tắt) khớp oracle vét cạn trên 9 ca cố định + 2.759 prefix (`run.cmd check`). Trên dữ liệu thật, mọi lần chạy xong ở cùng dataset/ngưỡng đều có cùng SHA-256 của tập HUI (`components_agreement.txt`: 0 lệch). Vậy component chỉ đổi lượng công việc, không đổi kết quả.

| Component | Biến thể | Kết quả chính |
|---|---|---|
| **Thứ tự item** | TWU tăng dần (mặc định) / ID / utility tăng dần (thứ tự của SUM gốc) | Ảnh hưởng **lớn nhất**. Chess 600K: TWU 0,45 s; utility 7,8 s (17×); ID 22,8 s (51×). Số join: 26 nghìn / 685 nghìn / 1,99 triệu. Chess 500K và Connect: ID và utility vượt 60 s. Foodmart chỉ chậm 1,3–1,4× |
| **Cắt nhánh RU** | bật / tắt | **Bắt buộc với dữ liệu dense**: tắt RU thì Chess, Mushroom, Connect đều vượt 60 s ở mọi ngưỡng. Foodmart (sparse): chậm 1,1–1,4× ở ngưỡng thấp, 6,1× ở ngưỡng 6.006 |
| **Lọc TWU** | bật / tắt | **Không thay đổi đáng kể** (cùng số join, thời gian ±5%). Lý do: cận RU của một item không lớn hơn TWU của nó, nên item có TWU < minUtil cũng bị RU cắt ngay ở mức đơn |
| **Chiến lược duyệt** | DFS / BFS | Cùng số join, thời gian chênh ≤ 25%, nhưng **bộ nhớ tăng mạnh**: Chess 500K 211 → 1.179 MB (5,6×); Connect 16M 395 → 1.940 MB (4,9×), vì BFS giữ mọi danh sách của một tầng |
| **Cấu trúc dữ liệu** | mảng sắp xếp / HashMap + BitSet | Cùng thứ tự ID: Mushroom 350K 2,8 s → 10,2 s (3,6×); Chess 700K 5,4 s → 26,6 s (4,9×); Foodmart 1.202 2,1 s → 4,4 s (2,1×); bộ nhớ tăng 1,3–1,6× |

**Diễn giải cho báo cáo:**
- Thứ tự TWU tăng dần đặt item "nhẹ" lên trước, nên phần remaining utility của các tiền tố nhỏ đi nhanh, cận RU chặt hơn và cắt nhánh sớm hơn. Thứ tự utility của SUM gốc tốt hơn ID nhưng vẫn kém TWU một bậc độ lớn trên Chess.
- Cận RU là component quyết định tính khả thi trên dữ liệu dense; lọc TWU trở nên thừa khi đã có RU.
- DFS hợp lý hơn BFS vì cùng thời gian nhưng ít bộ nhớ hơn nhiều.
- Bản giữa kỳ chậm chủ yếu do thứ tự ID (đến hàng chục lần trên Chess), cấu trúc HashMap chỉ đóng góp thêm 2–5×.

**Miền dữ liệu phù hợp:** trên dữ liệu **dense** (Chess, Mushroom, Connect), SUM-Safe với thứ tự TWU + RU rất nhanh. Trên dữ liệu **sparse có nhiều item** (Foodmart, 1.559 item), SUM-Safe làm hàng chục triệu phép join rỗng (52,9 triệu ở minUtil 1.202) vì không có cơ chế kiểm tra đồng xuất hiện (EUCS) như FHM/IM-HUI. Đây là component nên bổ sung tiếp theo.

Hình: `comp_slowdown.png` (mức chậm đi khi thay từng component, thang log), `comp_time.png`, `comp_memory.png`, `comp_joins.png` (theo minUtil).

## 2. So sánh incremental với thuật toán mới

| Thuật toán | Nguồn | Cách cập nhật |
|---|---|---|
| **SUM-Safe** (nhóm) | `src/algorithms/sum/AlgoSUMSafe.java` | Giữ lịch sử từng item trong RAM, chỉ đọc đợt mới, khai phá lại trên lịch sử |
| **IM-HUI** (2025) | Meruva & Venkateswarlu, *Engineering, Technology & Applied Science Research* 15(1):19396–19400, 2025, DOI 10.48084/etasr.9295. **Nhóm tự cài lại** từ mã giả (bài không công bố code): `src/algorithms/imhui/AlgoIMHUI.java` | Giữ toàn bộ transaction trong RAM, sau mỗi đợt chạy lại Algorithm 1 (utility-list + EUCS + RU, kiểu FHM) |
| **EIHI** (2015) | SPMF, nguyên vẹn; là baseline incremental mà bài báo SUM dùng | Cập nhật utility-list và cây trie |

Đã tìm thêm các thuật toán incremental HUIM từ 2025 trở đi (iHUIM – LNCS 2025, CHUPM-Stream – Applied Intelligence 2025, CHUI cho DB động – EAAI 2025) nhưng toàn văn bị khóa và không có code; IM-HUI là bài duy nhất đọc được đầy đủ và có mã giả.

**Kiểm chứng IM-HUI:** khớp oracle trên 2.759 prefix và 1.759 snapshot gia tăng; trên dữ liệu thật cùng SHA-256 với SUM-Safe, EIHI và ULB-Miner (`incremental_agreement.txt`: 0 lệch).

Thiết lập: 5 đợt bằng nhau, ngưỡng cố định (Chess 600K, Mushroom 400K, Foodmart 2.403, Connect 18M), SUM-Safe không dùng cửa sổ reinduction để giải cùng bài toán.

| Dataset | SUM-Safe | IM-HUI | EIHI | Ghi chú |
|---|---:|---:|---:|---|
| Chess | **0,56 s** | 3,41 s | 14,77 s | SUM-Safe nhanh hơn IM-HUI 6×, EIHI 26× |
| Mushroom | **0,61 s** | 2,14 s | 2,21 s | nhanh hơn ~3,5× |
| Connect | **2,49 s** | 19,76 s | 50,08 s | nhanh hơn 8× và 20× |
| Foodmart | 3,43 s | **0,38 s** | 0,49 s | SUM-Safe **chậm hơn 9×**: dữ liệu sparse, thiếu EUCS |

(Tổng thời gian của 5 đợt, trung vị 3 lần chạy.)

**Diễn giải:** SUM-Safe thắng rõ trên dữ liệu dense nhờ thứ tự TWU và cận RU, đồng thời không phải dựng lại danh sách từ transaction ở mỗi đợt. Trên Foodmart, EUCS của IM-HUI/EIHI loại phần lớn các cặp item không bao giờ đi cùng nhau, nên chúng nhanh hơn. Kết luận này khớp với phần thay component: EUCS là component còn thiếu của SUM-Safe.

Hình: `inc_time.png`, `inc_memory.png` (theo số transaction sau mỗi đợt), `inc_total.png` (tổng thời gian).

## 3. Giới hạn cần nêu

- IM-HUI là bản nhóm cài lại; những chỗ bài báo không nói rõ (DTB giữ trong RAM, thứ tự TWU, thủ tục construct của FHM, EUCS dạng ma trận) được ghi trong Javadoc của `AlgoIMHUI`.
- Một máy, 3 lần lặp, deadline 60 giây; các biến thể vượt deadline được ghi `TIMEOUT` và các điểm khó hơn ghi `SKIPPED`, không vẽ.
- Bộ nhớ là peak heap lấy mẫu mỗi 5 ms (xấp xỉ, cùng cách đo cho mọi thuật toán).
- Thay đổi mặc định so với giữa kỳ: SUM-Safe dùng mảng và thứ tự TWU (bản giữa kỳ giữ nguyên trong `AlgoSUMSafeMap.java`). Output không đổi.
