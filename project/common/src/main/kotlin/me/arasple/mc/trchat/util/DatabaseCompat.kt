package me.arasple.mc.trchat.util

/**
 * 旧版 MySQL Connector/J（5.x）使用过的驱动类名。
 *
 * 这些类名在新驱动里只是一个兼容壳，连接时会打印弃用警告，Connector/J 9 之后随时可能被移除 (#450 / #508)。
 */
private val LEGACY_MYSQL_DRIVERS = mapOf(
    "com.mysql.jdbc.driver" to "com.mysql.cj.jdbc.Driver"
)

/**
 * 返回 [configured] 应该被替换成的驱动类名，不需要改动时返回 null。
 */
fun modernMySQLDriver(configured: String?): String? {
    val name = configured?.trim().orEmpty()
    if (name.isEmpty()) return null
    return LEGACY_MYSQL_DRIVERS[name.lowercase()]
}

/**
 * 数据库连接失败的常见原因，用来给服主一条能直接照做的提示。
 */
enum class DatabaseFailure {
    /** 驱动类找不到 / 驱动与连接串不匹配 */
    DRIVER,

    /** 账号认证失败（旧驱动 + MySQL 8/9、公钥未允许等） */
    AUTHENTICATION,

    /** 用户名密码错误、数据库不存在 */
    ACCESS,

    /** 地址、端口、防火墙、连接超时 */
    NETWORK
}

/**
 * 从异常信息里判断数据库连接失败的原因，判断不出来时返回 null。
 *
 * [messages] 通常是异常链上各个 throwable 的 message 与类名。
 */
fun classifyDatabaseFailure(messages: List<String>): DatabaseFailure? {
    val text = messages.filterNotNull().joinToString(" ").lowercase()
    if (text.isBlank()) return null
    return when {
        text.contains("no suitable driver") || text.contains("classnotfound") ||
            text.contains("driver class") -> DatabaseFailure.DRIVER

        text.contains("authentication protocol") || text.contains("authentication plugin") ||
            text.contains("public key retrieval") || text.contains("auth plugin") -> DatabaseFailure.AUTHENTICATION

        text.contains("access denied") || text.contains("unknown database") ||
            text.contains("database not found") -> DatabaseFailure.ACCESS

        text.contains("communications link failure") || text.contains("connection refused") ||
            text.contains("connect timed out") || text.contains("connection timed out") ||
            text.contains("failed to initialize pool") -> DatabaseFailure.NETWORK

        else -> null
    }
}
