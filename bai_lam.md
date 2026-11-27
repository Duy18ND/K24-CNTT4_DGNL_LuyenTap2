# Bài làm CinemaBox – Database + Backend

Họ tên: (điền họ tên của bạn)
Mã sinh viên: (điền MSSV của bạn)
Lớp: K24-CNTT4

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/showtimes/{id}
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có): Đã chạy kiểm thử SQL Intern/Fresher trên H2 chế độ MySQL và API Showtime/Customer bằng `Pha1KiemTraTest`.

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Sử dụng **Pessimistic Lock (`@Lock(LockModeType.PESSIMISTIC_WRITE)`)** trong `ShowtimeRepository.findByIdForUpdate(id)` (`SELECT ... FOR UPDATE` trên hàng `showtimes` tương ứng) kết hợp `@Transactional` tại `BookingService.create`. Khi nhiều request đặt cùng lúc vào một suất chiếu, chỉ một transaction giữ khóa hàng tại một thời điểm để kiểm tra và trừ `available_seats`, các request khác chờ theo `LOCK_TIMEOUT=10000` (cấu hình sẵn trong `application.properties`) nên không đọc nhầm số ghế cũ, không bán vượt và cũng không từ chối nhầm khi suất vẫn còn ghế hoặc khi một luồng trước bị lỗi thanh toán và hoàn tác. Các suất chiếu khác nhau khóa trên dòng khác nhau nên vẫn xử lý song song. Ngoài ra đã bổ sung `CONSTRAINT ck_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql` để CSDL tự chặn ở tầng cuối; đã kiểm chứng bằng các test đồng thời đa luồng trong `Pha2BookingTest`.

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ luồng `BookingService.create` nằm trong `@Transactional`. Sau khi trừ `available_seats` và gọi `saveAndFlush`, hệ thống gọi `paymentGateway.charge(customerId, totalAmount)`. Nếu cổng thanh toán ném `PaymentFailedException` (một `RuntimeException`), Spring tự động rollback toàn bộ transaction (hoàn tác cập nhật `available_seats` trên `showtimes` và không ghi nhận bất kỳ dòng `bookings` nào), đồng thời `GlobalExceptionHandler` chuyển `PaymentFailedException` thành HTTP `402 PAYMENT_FAILED`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

- `Pha1KiemTraTest`:
  - `sqlIntern_i1_i2_i3_dungCotVaKetQua`: chạy trực tiếp `i1`, `i2`, `i3` trên H2 chế độ MySQL, kiểm tra tên cột, lọc và thứ tự sắp xếp.
  - `sqlFresher_f1_reviews_rangBuocHoatDongDung`: kiểm tra `f1_reviews.sql` tự sinh `id`, `created_at`, cho phép `content` rỗng và chặn các insert vi phạm (`UNIQUE`, `CHECK rating 1..5`, `FK`, `content > 500`).
  - `sqlFresher_f2_f3_dungSoLieuVaThuTu`: kiểm tra `f2` giữ đủ phim chưa có vé (`so_ve=0, doanh_thu=0`) và `f3` đúng nhóm khách chi tiêu `>= 500000`.
  - `showtimeApi_200_va_404_va_400`: kiểm tra `GET /api/showtimes/{id}` trả `200`, `404 NOT_FOUND`, `400 BAD_REQUEST`.
  - `customerApi_tao_xem_phanTrang_va_loi` & `customerApi_phanTrang_va_thamSoSai`: kiểm tra `POST/GET /api/customers`, mặc định `STANDARD`, trùng email `409 CONFLICT`, validate `400 VALIDATION_FAILED` có `details`, JSON/tham số sai trả `400` không trả `500`.
- `Pha2BookingTest`:
  - `datVeThanhCong_giamGiaGoldLamTronXuong_vaTruGhe`: kiểm tra đặt vé `201`, giảm giá `10%` cho khách `GOLD` làm tròn xuống (`(raw * 9) / 10`), có `paymentRef`, trừ `available_seats`.
  - `thanhToanBiTuChoi_tra402VaHoanTacDuLieu`: kiểm tra khi `totalAmount > 1.000.000` trả `402 PAYMENT_FAILED`, `available_seats` hoàn tác nguyên vẹn và không có vé `CONFIRMED` nào được lưu.
  - `datVeKhongDuGhe_duLieuSai_vaKhongTonTai`: kiểm tra `409 NOT_ENOUGH_SEATS`, `400 VALIDATION_FAILED`, `400 BAD_REQUEST`, `404 NOT_FOUND`.
  - `huyVe_traLaiGheVaChanHuyLanHai`: kiểm tra `POST /api/bookings/{id}/cancel` trả `200 CANCELLED` và hoàn ghế; huỷ lần 2 trả `409 INVALID_STATE`; vé không tồn tại trả `404`.
  - `coSoDuLieu_tuChanSoGheAm`: kiểm tra trực tiếp `UPDATE showtimes SET available_seats = -1` bị DB chặn bởi `CHECK` constraint.
  - `datVeDongThoiMotSuat_khongBanVuotGheVaKhongTuChoiNham`: 25 luồng đặt cùng lúc 1 suất 10 ghế -> đúng 10 `201`, 15 `409`, còn 0 ghế.
  - `datVeDongThoiHaiSuat_khongBanVuotVaSoGheKhop`: đặt song song 2 suất khác nhau -> không suất nào bán vượt, số ghế khớp vé `CONFIRMED`.
  - `datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung`: 16 luồng đặt cùng lúc lẫn luồng vượt hạn mức thanh toán (`402`) -> không phát sinh `500`, mã trả về đúng, `ghế ban đầu == ghế còn lại + tổng vé CONFIRMED mới`.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Cách chống bán vượt ghế khi nhiều luồng đặt cùng lúc và có luồng thanh toán chậm 80ms / lỗi thanh toán | Gợi ý 2 hướng: (a) tách transaction giữ chỗ trước + hoàn trả bằng code khi lỗi, hoặc (b) dùng `@Lock(LockModeType.PESSIMISTIC_WRITE)` trong 1 `@Transactional` | Chọn hướng **(b) Pessimistic Lock + `@Transactional`**, giữ việc trừ ghế + `saveAndFlush` trước `charge()` để đảm bảo `PaymentFailedException` rollback sạch và không từ chối nhầm luồng hợp lệ khi luồng trước bị lỗi thanh toán. Đã kiểm chứng bằng test đa luồng `datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung` chạy xanh với 16 luồng. |
| 2 | Cách làm tròn giảm giá 10% cho khách hạng `GOLD` và xử lý huỷ vé `POST /api/bookings/{id}/cancel` | Gợi ý dùng `(rawAmount * 9) / 10` bằng số nguyên `long` và dùng `findByIdForUpdate` trên cả `Booking` rồi `Showtime` khi huỷ vé | Giữ nguyên phép chia nguyên `(rawAmount * 9) / 10` để tránh sai số dấu phẩy động và tránh lỗi làm tròn ngược của `raw - raw/10`; giữ khóa `Booking` trước `Showtime` để tránh huỷ trùng 2 lần và tránh deadlock với luồng tạo vé. Đã kiểm chứng bằng `datVeThanhCong_giamGiaGoldLamTronXuong_vaTruGhe` (55.555 -> 49.999) và `huyVe_traLaiGheVaChanHuyLanHai`. |
| 3 | Cách viết test đa luồng bằng `MockMvc` và ràng buộc DB không âm | Gợi ý dùng `ExecutorService` + `CountDownLatch` đồng bộ thời điểm chạy và thêm `CHECK (available_seats >= 0)` trong `schema.sql` | Giữ `CountDownLatch` để ép các luồng nổ cùng lúc; sửa phần dọn dữ liệu test dùng `temp` showtime riêng và xóa sạch ở `finally` để không ảnh hưởng `data.sql` và các test khác. Đã kiểm chứng toàn bộ bằng `mvn test` và `mvn -DskipTests package` chạy xanh. |
