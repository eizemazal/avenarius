package com.avenarius.app.net

actual fun deviceProfile(deviceId: String): DeviceProfile = syntheticDeviceProfile(deviceId)
