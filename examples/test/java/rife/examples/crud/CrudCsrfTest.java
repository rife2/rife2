package rife.examples.crud;

import org.junit.jupiter.api.Test;
import rife.database.Datasource;
import rife.engine.Site;
import rife.test.MockConversation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CrudCsrfTest {
    @Test
    void everyExampleProtectsItsForms() {
        List<Function<Datasource, Site>> sites = List.of(CrudShop::new, CrudHelpdesk::new, CrudMeetups::new, CrudNewsroom::new);
        var warnings = new ArrayList<String>();
        var handler = new Handler() {
            public void publish(LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(record.getMessage());
                }
            }
            public void flush() { }
            public void close() { }
        };
        var logger = Logger.getLogger("rife.crud");
        logger.addHandler(handler);
        try {
            for (var site : sites) {
                new MockConversation(site.apply(new Datasource("org.h2.Driver", "jdbc:h2:mem:crud_csrf_test", "sa", "", 1)));
            }
        } finally {
            logger.removeHandler(handler);
        }
        assertEquals(List.of(), warnings);
    }
}
