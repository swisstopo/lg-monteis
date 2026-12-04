// Starts the TimescaleDB that Flyway migrates and jOOQ generates its sources from, for the module
// that runs this script (core and pipeline, via groovy-maven-plugin in generate-sources). Exposes
// the JDBC URL as the Maven property codegen.db.url. Skipped with -Djooq.codegen.skip=true.
//
// Maven does not interpolate ${...} in this file: values come from the plugin's bindings
// (properties, project) at runtime.

import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import org.testcontainers.utility.MountableFile

if (properties['jooq.codegen.skip'] == 'true') {
    log.info("Skipping TimescaleDB Testcontainer for jOOQ codegen in ${project.artifactId}.")
    return
}

log.info("Starting TimescaleDB Testcontainer for jOOQ codegen in ${project.artifactId}...")

def db = new PostgreSQLContainer(
        DockerImageName.parse('timescale/timescaledb:latest-pg18').asCompatibleSubstituteFor('postgres'))
        .withDatabaseName('monteis')
        .withUsername('user')
        .withPassword('pwd')
        .withCopyFileToContainer(
                MountableFile.forHostPath("${project.basedir}/../docker/dataset-init/init.sql"),
                '/docker-entrypoint-initdb.d/init.sql')
db.start()

project.properties.setProperty('codegen.db.url', db.jdbcUrl)
log.info("TimescaleDB for jOOQ codegen in ${project.artifactId} started at ${db.jdbcUrl}")
