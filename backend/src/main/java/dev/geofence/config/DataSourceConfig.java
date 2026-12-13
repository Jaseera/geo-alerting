package dev.geofence.config;

import dev.geofence.tools.MigrateMain;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The DB password comes from a mounted file (generated on the target at first start). */
@Configuration
public class DataSourceConfig {

    @Bean
    public DataSource dataSource(@Value("${spring.datasource.url}") String url,
                                 @Value("${spring.datasource.username}") String user,
                                 @Value("${spring.datasource.password:}") String password,
                                 @Value("${app.db.pool-size:20}") int pool) throws java.io.IOException {
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl(url);
        c.setUsername(user);
        c.setPassword(password.isEmpty() ? MigrateMain.password() : password);
        c.setMaximumPoolSize(pool);
        c.setPoolName("db");
        return new HikariDataSource(c);
    }
}
