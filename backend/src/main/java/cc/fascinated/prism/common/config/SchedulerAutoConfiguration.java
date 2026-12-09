package cc.fascinated.prism.common.config;

import com.github.kagkarlsson.scheduler.boot.autoconfigure.DbSchedulerAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Registers db-scheduler's auto-configuration after Spring Boot's DataSource one. The starter orders itself after
 * the Boot 3 package name of {@code DataSourceAutoConfiguration}, which Boot 4 moved, so on its own it is evaluated
 * before the DataSource exists and silently creates no scheduler. The starter's own entry is excluded in
 * {@code application.yml}.
 */
@AutoConfiguration(after = DataSourceAutoConfiguration.class)
@Import(DbSchedulerAutoConfiguration.class)
public class SchedulerAutoConfiguration {
}
