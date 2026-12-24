package com.izarooni.wkem.util;

import com.izarooni.wkem.feature.Feature;
import com.izarooni.wkem.feature.Features;
import com.izarooni.wkem.service.Backbone;
import org.h2.jdbcx.JdbcConnectionPool;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * @author izarooni
 */
public final class Trunk {

    public static Connection getConnection() throws SQLException {
        if (closed) throw new SQLException("the database is closed");
        if (pool == null) {
            // by default H2 closes the database in its own shutdown hook, which runs at the same time as TerminateServerHook
            pool = JdbcConnectionPool.create("jdbc:h2:./storage/wkem;AUTO_SERVER=true;AUTO_RECONNECT=true;DB_CLOSE_ON_EXIT=FALSE", "root", "");
        }
        return pool.getConnection();
    }

    /**
     * Writes everything to the disk. The database can't be used afterwards
     */
    public static void close() throws SQLException {
        if (pool == null || closed) return;
        try (Connection con = pool.getConnection(); Statement st = con.createStatement()) {
            closed = true;
            st.execute("shutdown");
        }
    }

    public static void migrate(Connection con) throws IOException, SQLException {
        migrate(con, "db/init.sql");
        for (Feature feature : Features.getFeatures()) {
            for (String script : feature.migrations()) migrate(con, script);
        }
    }

    private static void migrate(Connection con, String script) throws IOException, SQLException {
        URL resource = Backbone.class.getClassLoader().getResource(script);
        assert resource != null;
        try (InputStream st = resource.openStream()) {
            try (InputStreamReader reader = new InputStreamReader(st)) {
                ScriptRunner.eval(con, reader);
                con.commit();
            }
        }
    }

    private static JdbcConnectionPool pool;
    private static volatile boolean closed;

    private Trunk() {
    }
}
