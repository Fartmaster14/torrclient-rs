package com.torrclient.rs.server

object ServerIpcContract {
    const val PACKAGE_NAME = "com.torrclient.rs.server"
    const val SERVICE_CLASS = "com.torrclient.rs.server.TorrServerService"
    const val PERMISSION = "com.torrclient.rs.permission.CONTROL_SERVER"
    const val MSG_START = 1
    const val MSG_STOP = 2
    const val MSG_CONFIGURE = 3
    const val MSG_GET_STATUS = 4
    const val MSG_ACK = 100
    const val KEY_ACK_OK = "ack_ok"
    const val KEY_ACK_ERROR = "ack_error"
    const val KEY_BIND_ADDR = "bind_addr"
    const val KEY_AUTO_START = "auto_start"
    const val KEY_READ_ONLY = "read_only"
    const val KEY_HTTP_AUTH = "http_auth"
    const val KEY_WORKER_THREADS = "worker_threads"
    const val KEY_ROOT_KEEP_ALIVE = "root_keep_alive"
    const val ACTION_REQUEST_BATTERY_EXEMPTION = "com.torrclient.rs.server.ACTION_REQUEST_BATTERY_EXEMPTION"
    const val ACCESSIBILITY_SERVICE_CLASS = "com.torrclient.rs.server.KeepAliveAccessibilityService"
}
