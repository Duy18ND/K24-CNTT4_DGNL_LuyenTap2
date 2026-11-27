package vn.rikkei.cinemabox.showtime;

import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    @EntityGraph(attributePaths = {"movie", "room"})
    Optional<Showtime> findWithDetailsById(Long id);
}
