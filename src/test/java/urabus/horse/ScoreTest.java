package urabus.horse;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class ScoreTest {
 @Test void empty(){var f=Score.evaluate(List.of(),"中山",2500);assertEquals(0,f.runs());assertNull(f.top3Rate());}
 @Test void winnerRanksAboveLast(){assertTrue(Score.evaluate(List.of(new Score.Run(1,"中山",2500)),"中山",2500).score()>Score.evaluate(List.of(new Score.Run(12,"中山",2500)),"中山",2500).score());}
 @Test void topThreeRate(){assertEquals(50.0,Score.evaluate(List.of(new Score.Run(3,"中山",2500),new Score.Run(4,"中山",2500)),"中山",2500).top3Rate());}
}
