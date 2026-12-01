package ch.swisstopo.monteis.pipeline.ITConfiguration;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.output.Slf4jLogConsumer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {
  private static final Logger log = LoggerFactory.getLogger(TestcontainersConfiguration.class);

  @Bean
  PostgreSQLContainer<?> database(@Value("${db.name}") String dbName) {
    String monteisRoot = System.getProperty("monteis.repo.root", "..");
    return new PostgreSQLContainer<>(
            DockerImageName.parse("timescale/timescaledb:latest-pg18")
                .asCompatibleSubstituteFor("postgres"))
        .withDatabaseName(dbName)
        .withCopyFileToContainer(
            MountableFile.forHostPath(monteisRoot + "/docker/dataset-init/init.sql"),
            "/docker-entrypoint-initdb.d/init.sql")
        .withLogConsumer(new Slf4jLogConsumer(log).withPrefix("DATABASE"));
  }

  @Bean
  DatabaseMigrations databaseMigrations(
      @Qualifier("database") PostgreSQLContainer<?> database,
      @Value("${db.flyway.user.name}") String flywayUserName,
      @Value("${db.flyway.user.pwd}") String flywayUserPwd) {
    String monteisRoot = System.getProperty("monteis.repo.root", "..");
    log.info("Migrating database...");
    Flyway.configure()
        .dataSource(database.getJdbcUrl(), flywayUserName, flywayUserPwd)
        .locations("filesystem:" + monteisRoot + "/db/schema")
        .load()
        .migrate();
    return new DatabaseMigrations();
  }

  static final class DatabaseMigrations {}

  @Bean
  SensorParameterFixture sensorParameterFixture(
      @Qualifier("database") PostgreSQLContainer<?> database,
      // the metadata tables exist only after the migration
      DatabaseMigrations databaseMigrations,
      @Value("${db.flyway.user.name}") String flywayUserName,
      @Value("${db.flyway.user.pwd}") String flywayUserPwd) {
    return new SensorParameterFixture(database.getJdbcUrl(), flywayUserName, flywayUserPwd);
  }

  @Bean
  DynamicPropertyRegistrar dynamicPropertyRegistrar(
      @Qualifier("database") PostgreSQLContainer<?> database) {
    return registry -> {
      registry.add("spring.datasource.url", database::getJdbcUrl);
    };
  }
}
