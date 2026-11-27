package vn.rikkei.cinemabox;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Kiểm thử Pha 2 (Đặt vé, hoàn tác khi thanh toán lỗi, huỷ vé, ràng buộc DB và đồng thời đa luồng).
 */
@SpringBootTest
@AutoConfigureMockMvc
class Pha2BookingTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private Showtime createTempShowtime(long price, int seats) {
        Showtime s = new Showtime();
        s.setMovie(movieRepository.findById(1L).orElseThrow());
        s.setRoom(roomRepository.findById(1L).orElseThrow());
        s.setStartTime(LocalDateTime.of(2026, 12, 20, 20, 0));
        s.setPrice(price);
        s.setAvailableSeats(seats);
        return showtimeRepository.saveAndFlush(s);
    }

    private void cleanupTempShowtime(Long showtimeId) {
        jdbc.update("DELETE FROM bookings WHERE showtime_id = ?", showtimeId);
        jdbc.update("DELETE FROM showtimes WHERE id = ?", showtimeId);
    }

    @Test
    void datVeThanhCong_giamGiaGoldLamTronXuong_vaTruGhe() throws Exception {
        Showtime temp = createTempShowtime(55_555L, 10);
        try {
            // Khách id=1 hạng GOLD: 55555 * 1 * 0.9 = 49999.5 -> làm tròn xuống = 49999
            String body = String.format("{\"customerId\": 1, \"showtimeId\": %d, \"quantity\": 1}", temp.getId());
            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.customerId").value(1))
                    .andExpect(jsonPath("$.showtimeId").value(temp.getId()))
                    .andExpect(jsonPath("$.quantity").value(1))
                    .andExpect(jsonPath("$.totalAmount").value(49999))
                    .andExpect(jsonPath("$.status").value("CONFIRMED"))
                    .andExpect(jsonPath("$.paymentRef", startsWith("PAY-")))
                    .andExpect(jsonPath("$.createdAt").isString());

            Showtime reloaded = showtimeRepository.findById(temp.getId()).orElseThrow();
            assertEquals(9, reloaded.getAvailableSeats());
        } finally {
            cleanupTempShowtime(temp.getId());
        }
    }

    @Test
    void thanhToanBiTuChoi_tra402VaHoanTacDuLieu() throws Exception {
        Showtime temp = createTempShowtime(200_000L, 10);
        try {
            // Khách id=2 (STANDARD): 200000 * 6 = 1200000 > 1000000 -> FakePaymentGateway từ chối
            String body = String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": 6}", temp.getId());
            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isPaymentRequired())
                    .andExpect(jsonPath("$.status").value(402))
                    .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

            Showtime reloaded = showtimeRepository.findById(temp.getId()).orElseThrow();
            assertEquals(10, reloaded.getAvailableSeats(), "Số ghế phải được hoàn tác về 10");

            Integer confirmedCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                    Integer.class, temp.getId());
            assertEquals(0, confirmedCount, "Không được còn vé CONFIRMED nào khi thanh toán bị từ chối");
        } finally {
            cleanupTempShowtime(temp.getId());
        }
    }

    @Test
    void datVeKhongDuGhe_duLieuSai_vaKhongTonTai() throws Exception {
        Showtime temp = createTempShowtime(80_000L, 2);
        try {
            // Không đủ ghế -> 409 NOT_ENOUGH_SEATS và không đổi dữ liệu
            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": 3}", temp.getId())))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));
            assertEquals(2, showtimeRepository.findById(temp.getId()).orElseThrow().getAvailableSeats());

            // quantity ngoài [1, 10] -> 400 VALIDATION_FAILED
            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": 11}", temp.getId())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.details[0].field").value("quantity"));

            // JSON hỏng -> 400 BAD_REQUEST
            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{bad json"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

            // Khách hoặc suất chiếu không tồn tại -> 404 NOT_FOUND
            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"customerId\": 9999, \"showtimeId\": 1, \"quantity\": 1}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NOT_FOUND"));

            mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"customerId\": 2, \"showtimeId\": 9999, \"quantity\": 1}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NOT_FOUND"));
        } finally {
            cleanupTempShowtime(temp.getId());
        }
    }

    @Test
    void huyVe_traLaiGheVaChanHuyLanHai() throws Exception {
        Showtime temp = createTempShowtime(80_000L, 5);
        try {
            String body = String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": 2}", temp.getId());
            MvcResult res = mvc.perform(post("/api/bookings")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andReturn();

            long bookingId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
            assertEquals(3, showtimeRepository.findById(temp.getId()).orElseThrow().getAvailableSeats());

            // Huỷ lần 1 -> 200 CANCELLED, hoàn 2 ghế
            mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(bookingId))
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
            assertEquals(5, showtimeRepository.findById(temp.getId()).orElseThrow().getAvailableSeats());

            // Huỷ lần 2 -> 409 INVALID_STATE
            mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value("INVALID_STATE"));

            // Huỷ vé không tồn tại -> 404 NOT_FOUND
            mvc.perform(post("/api/bookings/99999/cancel"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NOT_FOUND"));
        } finally {
            cleanupTempShowtime(temp.getId());
        }
    }

    @Test
    void coSoDuLieu_tuChanSoGheAm() {
        Showtime temp = createTempShowtime(80_000L, 5);
        try {
            assertThrows(DataIntegrityViolationException.class, () ->
                    jdbc.update("UPDATE showtimes SET available_seats = -1 WHERE id = ?", temp.getId()));
        } finally {
            cleanupTempShowtime(temp.getId());
        }
    }

    @Test
    void datVeDongThoiMotSuat_khongBanVuotGheVaKhongTuChoiNham() throws Exception {
        int initialSeats = 10;
        int totalThreads = 25;
        Showtime temp = createTempShowtime(50_000L, initialSeats);
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        try {
            CountDownLatch ready = new CountDownLatch(totalThreads);
            CountDownLatch start = new CountDownLatch(1);
            List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());

            for (int i = 0; i < totalThreads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        String body = String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": 1}", temp.getId());
                        int status = mvc.perform(post("/api/bookings")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                                .andReturn().getResponse().getStatus();
                        statuses.add(status);
                    } catch (Exception e) {
                        statuses.add(500);
                    }
                });
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

            long created = statuses.stream().filter(s -> s == 201).count();
            long notEnough = statuses.stream().filter(s -> s == 409).count();

            assertEquals(initialSeats, created, "Phải bán đúng bằng số ghế ban đầu");
            assertEquals(totalThreads - initialSeats, notEnough, "Các request dư phải trả 409");
            assertEquals(0, showtimeRepository.findById(temp.getId()).orElseThrow().getAvailableSeats());
        } finally {
            pool.shutdownNow();
            cleanupTempShowtime(temp.getId());
        }
    }

    @Test
    void datVeDongThoiHaiSuat_khongBanVuotVaSoGheKhop() throws Exception {
        Showtime s1 = createTempShowtime(60_000L, 6);
        Showtime s2 = createTempShowtime(70_000L, 8);
        int perShowtimeThreads = 12;
        int totalThreads = perShowtimeThreads * 2;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        try {
            CountDownLatch ready = new CountDownLatch(totalThreads);
            CountDownLatch start = new CountDownLatch(1);
            List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());

            for (int i = 0; i < totalThreads; i++) {
                long showtimeId = (i % 2 == 0) ? s1.getId() : s2.getId();
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        String body = String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": 1}", showtimeId);
                        int status = mvc.perform(post("/api/bookings")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                                .andReturn().getResponse().getStatus();
                        statuses.add(status);
                    } catch (Exception e) {
                        statuses.add(500);
                    }
                });
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

            assertFalse(statuses.contains(500));
            assertEquals(0, showtimeRepository.findById(s1.getId()).orElseThrow().getAvailableSeats());
            assertEquals(0, showtimeRepository.findById(s2.getId()).orElseThrow().getAvailableSeats());

            Integer sold1 = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                    Integer.class, s1.getId());
            Integer sold2 = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                    Integer.class, s2.getId());
            assertEquals(6, sold1);
            assertEquals(8, sold2);
        } finally {
            pool.shutdownNow();
            cleanupTempShowtime(s1.getId());
            cleanupTempShowtime(s2.getId());
        }
    }

    @Test
    void datVeDongThoiLanThanhToanLoi_duLieuVaMaTraVeDung() throws Exception {
        int initialSeats = 10;
        Showtime temp = createTempShowtime(150_000L, initialSeats); // 2 vé=300k (OK), 7 vé=1.05M (402)
        int totalThreads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        try {
            CountDownLatch ready = new CountDownLatch(totalThreads);
            CountDownLatch start = new CountDownLatch(1);
            List<String> results = Collections.synchronizedList(new ArrayList<>());

            for (int i = 0; i < totalThreads; i++) {
                final int qty = (i % 2 == 0) ? 2 : 7;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        String body = String.format("{\"customerId\": 2, \"showtimeId\": %d, \"quantity\": %d}", temp.getId(), qty);
                        MvcResult res = mvc.perform(post("/api/bookings")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                                .andReturn();
                        int status = res.getResponse().getStatus();
                        String err = "";
                        if (status != 201) {
                            JsonNode node = objectMapper.readTree(res.getResponse().getContentAsString());
                            err = node.get("error").asText();
                        }
                        results.add(qty + ":" + status + ":" + err);
                    } catch (Exception e) {
                        results.add(qty + ":500:ERR");
                    }
                });
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));

            for (String r : results) {
                assertFalse(r.contains(":500:"), "Không được phát sinh 500: " + r);
                assertTrue(r.contains(":201:") || r.contains(":402:PAYMENT_FAILED") || r.contains(":409:NOT_ENOUGH_SEATS"),
                        "Kết quả bất thường: " + r);
            }

            int available = showtimeRepository.findById(temp.getId()).orElseThrow().getAvailableSeats();
            Integer soldQty = jdbc.queryForObject(
                    "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                    Integer.class, temp.getId());
            Integer missingRef = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' AND (payment_ref IS NULL OR payment_ref = '')",
                    Integer.class, temp.getId());

            assertTrue(available >= 0);
            assertEquals(initialSeats, available + soldQty, "ghế ban đầu = ghế còn lại + vé CONFIRMED mới");
            assertEquals(initialSeats, soldQty, "8 luồng hợp lệ (2 vé/luồng) phải mua hết 10 ghế");
            assertEquals(0, missingRef);
        } finally {
            pool.shutdownNow();
            cleanupTempShowtime(temp.getId());
        }
    }
}
