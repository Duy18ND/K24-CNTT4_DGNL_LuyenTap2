package vn.rikkei.cinemabox;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * Kiểm thử toàn bộ các yêu cầu Pha 1 (SQL Intern/Fresher + Showtime API + Customer API).
 */
@SpringBootTest
@AutoConfigureMockMvc
class Pha1KiemTraTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String readSql(String relativePath) throws Exception {
        String raw = Files.readString(Path.of(relativePath), StandardCharsets.UTF_8);
        return raw.lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b)
                .trim();
    }

    private List<String> lowerKeys(Map<String, Object> row) {
        return row.keySet().stream().map(String::toLowerCase).toList();
    }

    private Object getIgnoreCase(Map<String, Object> row, String key) {
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    @Test
    void sqlIntern_i1_i2_i3_dungCotVaKetQua() throws Exception {
        // I1: 4 phim ACTION, sắp xếp release_date DESC, title ASC
        List<Map<String, Object>> i1 = jdbc.queryForList(readSql("sql/intern/i1_phim_hanh_dong.sql"));
        assertEquals(4, i1.size());
        assertEquals(List.of("title", "release_date"), lowerKeys(i1.get(0)));
        assertEquals("Cuộc Đua Cuối Cùng", getIgnoreCase(i1.get(0), "title"));
        assertEquals("Mật Mã Biển Đông", getIgnoreCase(i1.get(3), "title"));

        // I2: Suất chiếu 05/12/2026 có available_seats >= 20 -> 6 suất (id 3, 4, 5, 6, 11, 12)
        List<Map<String, Object>> i2 = jdbc.queryForList(readSql("sql/intern/i2_suat_chieu_05_12.sql"));
        assertEquals(6, i2.size());
        assertEquals(List.of("title", "room_name", "start_time", "available_seats"), lowerKeys(i2.get(0)));
        // Cùng 14:00:00 -> Phòng 2 trước Phòng IMAX
        assertEquals("Phòng 2", getIgnoreCase(i2.get(2), "room_name"));
        assertEquals("Phòng IMAX", getIgnoreCase(i2.get(3), "room_name"));

        // I3: Vé CONFIRMED của an.nguyen@example.com -> 3 vé, xếp theo start_time ASC
        // booking 1 (04/12 19:00), booking 13 (05/12 00:00), booking 2 (05/12 09:30)
        List<Map<String, Object>> i3 = jdbc.queryForList(readSql("sql/intern/i3_ve_cua_khach.sql"));
        assertEquals(3, i3.size());
        assertEquals(List.of("booking_id", "title", "start_time", "quantity", "total_amount"), lowerKeys(i3.get(0)));
        assertEquals(1L, ((Number) getIgnoreCase(i3.get(0), "booking_id")).longValue());
        assertEquals(13L, ((Number) getIgnoreCase(i3.get(1), "booking_id")).longValue());
        assertEquals(2L, ((Number) getIgnoreCase(i3.get(2), "booking_id")).longValue());
    }

    @Test
    void sqlFresher_f1_reviews_rangBuocHoatDongDung() throws Exception {
        jdbc.execute("DROP TABLE IF EXISTS reviews");
        try {
            jdbc.execute(readSql("sql/fresher/f1_reviews.sql"));

            // Chèn hợp lệ không truyền id và created_at, content NULL
            jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating, content) VALUES (1, 1, 5, NULL)");
            Map<String, Object> row = jdbc.queryForMap("SELECT * FROM reviews WHERE customer_id = 1 AND movie_id = 1");
            assertNotNull(getIgnoreCase(row, "id"));
            assertNotNull(getIgnoreCase(row, "created_at"));

            // Trùng (customer_id, movie_id) -> chặn
            assertThrows(DataAccessException.class,
                    () -> jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating) VALUES (1, 1, 4)"));

            // Rating ngoài 1..5 -> chặn
            assertThrows(DataAccessException.class,
                    () -> jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating) VALUES (1, 2, 0)"));
            assertThrows(DataAccessException.class,
                    () -> jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating) VALUES (1, 2, 6)"));

            // FK không tồn tại -> chặn
            assertThrows(DataAccessException.class,
                    () -> jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating) VALUES (9999, 2, 5)"));
            assertThrows(DataAccessException.class,
                    () -> jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating) VALUES (1, 9999, 5)"));

            // content > 500 ký tự -> chặn
            String over500 = "a".repeat(501);
            assertThrows(DataAccessException.class,
                    () -> jdbc.update("INSERT INTO reviews (customer_id, movie_id, rating, content) VALUES (2, 2, 5, ?)", over500));
        } finally {
            jdbc.execute("DROP TABLE IF EXISTS reviews");
        }
    }

    @Test
    void sqlFresher_f2_f3_dungSoLieuVaThuTu() throws Exception {
        // F2: tất cả 10 phim, phim chưa bán vé (Vũ Điệu Rồng Con) có so_ve = 0, doanh_thu = 0
        List<Map<String, Object>> f2 = jdbc.queryForList(readSql("sql/fresher/f2_doanh_thu_theo_phim.sql"));
        assertEquals(10, f2.size());
        assertEquals(List.of("title", "so_ve", "doanh_thu"), lowerKeys(f2.get(0)));
        Map<String, Object> lastMovie = f2.get(9);
        assertEquals("Vũ Điệu Rồng Con", getIgnoreCase(lastMovie, "title"));
        assertEquals(0L, ((Number) getIgnoreCase(lastMovie, "so_ve")).longValue());
        assertEquals(0L, ((Number) getIgnoreCase(lastMovie, "doanh_thu")).longValue());

        // F3: khách tổng chi tiêu >= 500000 -> Bình (800k), Đức (645k), Cường (558k), Hà (540k)
        List<Map<String, Object>> f3 = jdbc.queryForList(readSql("sql/fresher/f3_khach_chi_tieu_cao.sql"));
        assertEquals(4, f3.size());
        assertEquals(List.of("full_name", "email", "so_lan_dat", "tong_chi_tieu"), lowerKeys(f3.get(0)));
        assertEquals("binh.tran@example.com", getIgnoreCase(f3.get(0), "email"));
        assertEquals(3L, ((Number) getIgnoreCase(f3.get(0), "so_lan_dat")).longValue());
        assertEquals(800000L, ((Number) getIgnoreCase(f3.get(0), "tong_chi_tieu")).longValue());
    }

    @Test
    void showtimeApi_200_va_404_va_400() throws Exception {
        mvc.perform(get("/api/showtimes/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.movieTitle").value("Biệt Đội Sấm Sét"))
                .andExpect(jsonPath("$.roomName").value("Phòng IMAX"))
                .andExpect(jsonPath("$.startTime").value("2026-12-04T19:00:00"))
                .andExpect(jsonPath("$.price").value(120000))
                .andExpect(jsonPath("$.availableSeats").value(35));

        mvc.perform(get("/api/showtimes/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/showtimes/9999"));

        mvc.perform(get("/api/showtimes/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    @Transactional
    void customerApi_tao_xem_phanTrang_va_loi() throws Exception {
        // Tạo hợp lệ không gửi memberLevel -> mặc định STANDARD
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Trần Thị Thu",
                                  "email": "thu.tran.test@example.com",
                                  "phone": "0912345678"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.fullName").value("Trần Thị Thu"))
                .andExpect(jsonPath("$.email").value("thu.tran.test@example.com"))
                .andExpect(jsonPath("$.phone").value("0912345678"))
                .andExpect(jsonPath("$.memberLevel").value("STANDARD"))
                .andExpect(jsonPath("$.createdAt").isString());

        // Email trùng -> 409 CONFLICT
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Khách Trùng",
                                  "email": "an.nguyen@example.com"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("CONFLICT"));

        // Sai validation -> 400 VALIDATION_FAILED kèm details đúng field
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "   ",
                                  "email": "sai-dinh-dang",
                                  "phone": "12345",
                                  "memberLevel": "VIP"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details", hasSize(4)))
                .andExpect(jsonPath("$.details[*].field", hasItem("fullName")))
                .andExpect(jsonPath("$.details[*].field", hasItem("email")))
                .andExpect(jsonPath("$.details[*].field", hasItem("phone")))
                .andExpect(jsonPath("$.details[*].field", hasItem("memberLevel")));

        // JSON hỏng -> 400 BAD_REQUEST
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ json hong"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        // Xem chi tiết 200 và 404
        mvc.perform(get("/api/customers/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("an.nguyen@example.com"));

        mvc.perform(get("/api/customers/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void customerApi_phanTrang_va_thamSoSai() throws Exception {
        // Mặc định page=0, size=10 -> 8 bản ghi mẫu
        mvc.perform(get("/api/customers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").value(8))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.content", hasSize(8)))
                .andExpect(jsonPath("$.content[0].id").value(1));

        // Vượt quá số trang -> 200 content rỗng, totalElements vẫn 8
        mvc.perform(get("/api/customers?page=5&size=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(8))
                .andExpect(jsonPath("$.totalPages").value(2));

        // page âm, size ngoài 1..50, tham số không phải số -> 400 BAD_REQUEST
        mvc.perform(get("/api/customers?page=-1&size=10"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=0&size=0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=0&size=51"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }
}
