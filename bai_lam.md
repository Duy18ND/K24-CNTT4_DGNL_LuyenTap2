# Bài làm CinemaBox – Database + Backend

Họ tên: (Điền họ tên của bạn)
Mã sinh viên: (Điền MSV của bạn)
Lớp: (Điền lớp của bạn)

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/showtimes/{id}
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có): Bản giải mẫu đầy đủ kèm test kiểm chứng cho mục đích ôn tập.

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Sử dụng **Pessimistic Write Lock** (`@Lock(LockModeType.PESSIMISTIC_WRITE)` tương ứng `SELECT ... FOR UPDATE` ở tầng cơ sở dữ liệu) trên bản ghi `Showtime` tại `ShowtimeRepository.findByIdForUpdate` kết hợp ràng buộc `CHECK (available_seats >= 0)` trong `schema.sql`. Khi nhiều luồng cùng đặt vào một suất chiếu, các giao dịch truy cập cùng `showtime_id` được tuần tự hoá theo hàng (row-level lock) nên không bao giờ đọc cùng giá trị `available_seats` cũ, không bán vượt ghế và không từ chối nhầm yêu cầu hợp lệ; đồng thời các suất chiếu khác nhau vẫn xử lý song song. Cơ chế này đã được kiểm chứng bằng các test đa luồng (`CountDownLatch` + `ExecutorService`) trong `BookingApiTest`.

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ quy trình đặt vé nằm trong một phương thức `@Transactional` tại `BookingService.create`. Sau khi trừ `available_seats` và gọi `paymentGateway.charge(...)`, nếu cổng thanh toán ném `PaymentFailedException` (là `RuntimeException`), Spring Transaction Manager tự động rollback toàn bộ transaction về trạng thái trước khi đặt (khôi phục `available_seats`, không ghi bản ghi `Booking`), còn `GlobalExceptionHandler` ánh xạ ngoại lệ thành HTTP `402 PAYMENT_FAILED`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

1. `SqlVerificationTest`:
   - `i1_phimHanhDong_dungCotVaThuTu`: kiểm tra câu SQL I1 đúng cột và thứ tự `release_date DESC, title ASC`.
   - `i2_suatChieu0512_dungMocThoiGianGheVaSapXep`: kiểm tra SQL I2 lọc đúng ngày `05/12/2026`, `>= 20` ghế và sắp xếp đúng.
   - `i3_veCuaKhach_chiConfirmedVaDungThuTu`: kiểm tra SQL I3 chỉ lấy vé `CONFIRMED` theo email khách hàng.
   - `f1_reviews_rangBuocDayDu`: kiểm tra `CREATE TABLE reviews` chặn FK sai, `rating` ngoài `[1, 5]`, trùng `(customer_id, movie_id)`, `NULL` sai và `content > 500` ký tự.
   - `f2_doanhThuTheoPhim_duMoiPhimVaKhongNull`: kiểm tra SQL F2 trả đủ mọi phim, phim chưa bán có `0` (không `NULL`).
   - `f3_khachChiTieuCao_dungTapKhachVaThuTu`: kiểm tra SQL F3 lọc `HAVING SUM(total_amount) >= 500000` và sắp xếp đúng.
2. `ShowtimeAndCustomerApiTest`:
   - `getShowtime_hopLe_tra200VaDu6Truong`, `getShowtime_khongTonTai_tra404`, `getShowtime_idKhongPhaiSo_tra400`: kiểm tra API xem suất chiếu và lỗi đầu vào.
   - `createCustomer_hopLeKhongGuiMemberLevel_macDinhStandard`, `createCustomer_duLieuSai_tra400ValidationFailedVaDetails`, `createCustomer_emailTrung_tra409Conflict`, `createCustomer_jsonHong_tra400KhongTra500`: kiểm tra tạo khách hàng, Bean Validation `details`, trùng email và JSON lỗi.
   - `getCustomer_chiTietVa404`, `listCustomers_phanTrangVaThamSoSai`: kiểm tra chi tiết, phân trang và tham số `page`/`size` sai.
3. `BookingApiTest`:
   - `datVeThanhCong_giamGiaGoldLamTronXuong_vaTruGhe`: kiểm tra đặt vé thành công, giảm 10% làm tròn xuống cho hạng `GOLD` và trừ ghế.
   - `thanhToanBiTuChoi_tra402VaHoanTacDuLieu`: kiểm tra khi `FakePaymentGateway` từ chối (`> 1.000.000` đ) thì trả `402 PAYMENT_FAILED`, hoàn tác số ghế và không tạo vé `CONFIRMED`.
   - `datVeKhongDuGhe_vaDuLieuSai_vaKhongTonTai`: kiểm tra `409 NOT_ENOUGH_SEATS`, `400 VALIDATION_FAILED`, `404 NOT_FOUND`.
   - `huyVe_traLaiGheVaChanHuyLanHai`: kiểm tra `POST /api/bookings/{id}/cancel` trả ghế, chuyển `CANCELLED` và chặn huỷ lại bằng `409 INVALID_STATE`.
   - `coSoDuLieu_tuChanSoGheAm`: kiểm tra ràng buộc `CHECK (available_seats >= 0)` ở DB.
   - `datVeDongThoi_khongBanVuotGheVaKhongTuChoiNham`: kiểm tra 25 luồng đặt đồng thời vào suất 10 ghế.
   - `datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung`: kiểm tra 16 luồng đặt đồng thời lẫn các giao dịch vượt hạn mức thanh toán (`402`).

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Phân tích đề thi và hướng dẫn làm toàn bộ CinemaBox | Thiết kế SQL, DTO `record`, `GlobalExceptionHandler`, `PessimisticLock` cho `BookingService` và bộ test JUnit 5 | Giữ và kiểm chứng bằng `mvn test` trên H2 chế độ MySQL; kiểm tra kỹ định dạng lỗi `ApiError` và trường `details` theo đề |
| 2 | Cách xử lý đồng thời lẫn thanh toán lỗi với `FakePaymentGateway` (80ms) | Dùng `@Lock(LockModeType.PESSIMISTIC_WRITE)` trong `@Transactional` kết hợp `CHECK (available_seats >= 0)` | Giữ vì `LOCK_TIMEOUT=10000` + pool Hikari đảm bảo không deadlock, không từ chối nhầm khi giao dịch khác rollback; đã kiểm chứng bằng test 16 luồng hỗn hợp |
| 3 | Kiểm tra validation `memberLevel` lạ không bị 500 | Dùng `String memberLevel` + `@Pattern(regexp = "^(STANDARD\|GOLD)$")` thay vì enum trực tiếp | Giữ vì trả đúng `400 VALIDATION_FAILED` kèm tên trường trong `details` thay vì lỗi deserialize chung |
