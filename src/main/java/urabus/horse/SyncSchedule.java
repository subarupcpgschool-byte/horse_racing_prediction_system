package urabus.horse;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.springframework.scheduling.support.CronExpression;

/** The displayed schedule uses exactly the cron expression configured on SyncJob. */
final class SyncSchedule {
    private static final DateTimeFormatter FORMAT=DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss");

    static boolean enabled(boolean enabled,String cron) {
        return enabled && !"-".equals(cron);
    }

    static ZonedDateTime next(boolean enabled,String cron,ZonedDateTime now) {
        if(!enabled(enabled,cron))return null;
        return CronExpression.parse(cron).next(now.withZoneSameInstant(SyncJob.JST));
    }

    static String displayNext(boolean enabled,String cron,ZonedDateTime now) {
        if(!enabled(enabled,cron))return "停止中";
        var next=next(enabled,cron,now);
        return next==null?"実行予定なし":FORMAT.format(next);
    }

    private SyncSchedule(){}
}
