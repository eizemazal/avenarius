OLD = '''    override suspend fun markRead(
        chatId: Long,
        messageId: String,
        mark: Long,
    ) {
        // The server expects messageId as a NUMBER; sending it as a string makes
        // the server reply with an error AND drop the connection.
        val mid = messageId.toLongOrNull() ?: return
        transport.request(
            OP_MARK_READ,
            buildJsonObject {
                put("type", "READ_MESSAGE")
                put("chatId", chatId)
                put("messageId", mid)
                put("mark", mark)
            },
        )'''

NEW = '''    override suspend fun markRead(
        chatId: Long,
        messageId: String,
        mark: Long,
    ) {
        if (com.avenarius.app.net.GhostMode.enabled) return
        // The server expects messageId as a NUMBER; sending it as a string makes
        // the server reply with an error AND drop the connection.
        val mid = messageId.toLongOrNull() ?: return
        transport.request(
            OP_MARK_READ,
            buildJsonObject {
                put("type", "READ_MESSAGE")
                put("chatId", chatId)
                put("messageId", mid)
                put("mark", mark)
            },
        )'''

