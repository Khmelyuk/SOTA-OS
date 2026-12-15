package sotaos.api.cli

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

private fun defaultDatabasePath(): Path {
    val xdgDataHome = System.getenv("XDG_DATA_HOME")
        ?.takeIf(String::isNotBlank)
        ?.let(Path::of)
    val dataHome = xdgDataHome ?: Path.of(System.getProperty("user.home"), ".local", "share")
    return dataHome.resolve("sota-os").resolve("sota-os.db").toAbsolutePath().normalize()
}

internal fun <T> withStore(
    requestedPath: Path?,
    action: (sotaos.persistence.SqlDelightStore, Path) -> T
): T {
    val path = requestedPath ?: defaultDatabasePath()
    Files.createDirectories(path.parent)
    val driver = JdbcSqliteDriver("jdbc:sqlite:$path", Properties().apply {
        // SQLDelight opens fresh physical connections; configure FK on every open.
        setProperty("foreign_keys", "true")
    })
    return driver.use {
        action(sotaos.persistence.SqlDelightStore(driver), path)
    }
}
