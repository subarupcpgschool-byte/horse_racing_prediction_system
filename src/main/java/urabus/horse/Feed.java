package urabus.horse;
import java.time.*;
import java.math.BigDecimal;
import java.util.List;
public final class Feed {
    public record Horse(String horseKey,String name,String sex,Integer birthYear,LocalDate registeredOn,
                        String sireName,String damName,Long legacyHorseId,Boolean retired,Boolean overseas) {}
    public record Race(String raceKey,LocalDate raceDate,String racecourse,int raceNumber,String raceName,
                       String surface,Integer distanceM,String going,Instant startAt,String status,List<Entry> entries,List<Odds> odds,Boolean overseas) {}
    public record Entry(String horseKey,Integer frameNumber,Integer horseNumber,String jockey,String trainer,
                        BigDecimal carriedWeight,String status) {}
    public record Result(String raceKey,String horseKey,String finishRaw,String raceTime,BigDecimal bodyWeight,
                         BigDecimal finalOdds) {}
    public record Odds(String raceKey,String horseKey,Instant observedAt,BigDecimal winOdds) {}
    private Feed() {}
}
