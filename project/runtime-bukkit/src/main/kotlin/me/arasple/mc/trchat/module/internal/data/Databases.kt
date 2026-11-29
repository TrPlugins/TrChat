package me.arasple.mc.trchat.module.internal.data

import me.arasple.mc.trchat.api.event.CustomDatabaseEvent
import me.arasple.mc.trchat.module.conf.file.Settings
import me.arasple.mc.trchat.util.DatabaseFailure
import me.arasple.mc.trchat.util.classifyDatabaseFailure
import me.arasple.mc.trchat.util.modernMySQLDriver
import me.arasple.mc.trchat.util.print
import taboolib.common.LifeCycle
import taboolib.common.platform.Awake
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.function.console
import taboolib.common.platform.function.debug
import taboolib.common.platform.function.disablePlugin
import taboolib.common.platform.function.getDataFolder
import taboolib.expansion.Database
import taboolib.expansion.playerDatabase
import taboolib.expansion.setupPlayerDatabase
import taboolib.module.database.HostPostgreSQL
import taboolib.module.lang.sendLang
import taboolib.module.database.Database as DataSourceSettings
import java.io.File
import java.sql.DriverManager

//lateinit var globalPDC: DataContainer

@PlatformSide(Platform.BUKKIT)
object Databases {

    @Awake(LifeCycle.ENABLE)
    fun init() {
        // datasource.yml 只在第一次启动时生成，之后的升级不会覆盖它：
        // 老安装里仍是 5.x 的驱动类名，在新驱动上只是一个会打印弃用警告的兼容壳 (#450 / #508)；
        // 1.8 服务端自带的 SQLite 驱动没有实现 JDBC4 的 isValid，Hikari 启动校验会直接抛 AbstractMethodError
        prepareDataSource()
        warnIfStaleDriver()

        try {
            when (val type = Settings.conf.getString("Database.Method")?.uppercase()) {
                "LOCAL", "SQLITE", null -> setupPlayerDatabase()
                "SQL", "MYSQL" -> setupPlayerDatabase(
                    Settings.conf.getConfigurationSection("Database.SQL")!!,
                    Settings.conf.getString("Database.SQL.table")!! + "_v2"
                )
                "POSTGRESQL", "POSTGRES" -> playerDatabase = Database(
                    TypePostgreSQL(
                        HostPostgreSQL(Settings.conf.getConfigurationSection("Database.SQL")!!),
                        Settings.conf.getString("Database.SQL.table")!! + "_v2"
                    )
                )
                else -> {
                    val event = CustomDatabaseEvent(type)
                    event.call()
                    playerDatabase = event.database ?: error("Unsupported database type: $type")
                }
            }
//            globalPDC = DataContainer(".", playerDatabase!!)
        } catch (t: Throwable) {
            t.print("Failed to load database! Plugin will be disabled.")
            printDatabaseHint(t)
            disablePlugin()
        }
    }

    /**
     * 把老版本生成的数据源配置就地升级到当前驱动的要求。
     *
     * 只改能被确认的那几行，改完立即落盘，避免下次重启又回到旧值。
     */
    private fun prepareDataSource() {
        val settings = runCatching { DataSourceSettings.settingsFile }.getOrNull() ?: return
        val file = File(getDataFolder(), "datasource.yml")

        val configured = settings.getString("DefaultSettings.DriverClassName")
        val modern = modernMySQLDriver(configured)
        // 只有新驱动确实在类路径上才替换，避免把仍在使用旧驱动的环境改坏
        if (modern != null && runCatching { Class.forName(modern) }.isSuccess) {
            settings.set("DefaultSettings.DriverClassName", modern)
            updateLine(file, "DriverClassName", "'$modern'")
            console().sendLang("Database-Update-Driver", configured.orEmpty(), modern)
        }

        // 1.8 的 SQLite 驱动不支持 Connection.isValid，Hikari 需要一个校验语句才能启动
        if (usesSQLite() && settings.getString("DefaultSettings.ConnectionTestQuery").isNullOrBlank()) {
            settings.set("DefaultSettings.ConnectionTestQuery", "SELECT 1")
            updateLine(file, "ConnectionTestQuery", "SELECT 1")
            console().sendLang("Database-Update-Test-Query")
        }
    }

    /**
     * 只替换 `datasource.yml` 里的目标行，保留文件中的注释与排版。
     */
    private fun updateLine(file: File, key: String, value: String) {
        runCatching {
            if (file.isFile) {
                val text = file.readText()
                val updated = Regex("(?m)^(\\s*$key:\\s*).*$").replace(text) { "${it.groupValues[1]}$value" }
                if (updated != text) {
                    file.writeText(updated)
                }
            } else {
                DataSourceSettings.settingsFile.saveToFile(file)
            }
        }.onFailure { debug("Failed to update datasource.yml: ${it.message}") }
    }

    private fun usesSQLite(): Boolean {
        val method = Settings.conf.getString("Database.Method")?.uppercase() ?: return true
        return method == "LOCAL" || method == "SQLITE"
    }

    /**
     * 服务端 `libraries` 目录里可能同时留着旧版 MySQL 驱动，DriverManager 会先挑到它，
     * 于是换掉驱动类名也没用，连接 MySQL 8/9 仍然失败。这里按实际选中的驱动版本提醒一次 (#450 / #508)。
     */
    private fun warnIfStaleDriver() {
        val method = Settings.conf.getString("Database.Method")?.uppercase()
        if (method != "SQL" && method != "MYSQL") return
        val section = Settings.conf.getConfigurationSection("Database.SQL") ?: return
        val url = "jdbc:mysql://${section.getString("host", "localhost")}:${section.getString("port", "3306")}/"
        val driver = runCatching { DriverManager.getDriver(url) }.getOrNull() ?: return
        if (driver.majorVersion in 1..7) {
            console().sendLang("Database-Hint-Stale-Driver", "${driver.majorVersion}.${driver.minorVersion}")
        }
    }

    /**
     * 数据库连不上时给一条能直接照做的提示，而不是只留一句"插件已卸载"。
     */
    private fun printDatabaseHint(error: Throwable) {
        val messages = generateSequence(error) { it.cause }
            .take(8)
            .flatMap { sequenceOf(it.javaClass.name, it.message.orEmpty()) }
            .toList()
        val key = when (classifyDatabaseFailure(messages)) {
            DatabaseFailure.DRIVER -> "Database-Hint-Driver"
            DatabaseFailure.AUTHENTICATION -> "Database-Hint-Authentication"
            DatabaseFailure.ACCESS -> "Database-Hint-Access"
            DatabaseFailure.NETWORK -> "Database-Hint-Network"
            null -> return
        }
        console().sendLang(key)
    }

}
