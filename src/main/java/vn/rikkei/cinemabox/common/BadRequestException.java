package vn.rikkei.cinemabox.common;

/** Ném ra khi tham số truy vấn hoặc đầu vào không hợp lệ (trả 400 BAD_REQUEST). */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}

