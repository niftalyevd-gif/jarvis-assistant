package com.user.jarvis

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings

/**
 * Голосовое управление Wi-Fi, Bluetooth, авиарежимом и мобильными данными.
 * На современных Android многие действия только открывают настройки.
 */
object SystemToggles {

    fun tryHandle(context: Context, lower: String, rude: Boolean): String? {
        val l = lower.trim()

        if (l.contains("вайфай") || l.contains("wi-fi") || l.contains("wifi") || l.contains("вифи")) {
            return handleWifi(context, l, rude)
        }

        if (l.contains("bluetooth") || l.contains("блютуз") || l.contains("синий зуб")) {
            return handleBluetooth(context, l, rude)
        }

        if (l.contains("режим полёта") || l.contains("режим полета") || l.contains("авиарежим") || l.contains("airplane")) {
            return handleAirplane(context, l, rude)
        }

        if (l.contains("мобильные данные") || l.contains("мобильный интернет") || l.contains("сотовые данные")) {
            return handleMobileData(context, l, rude)
        }

        return null
    }

    private fun handleWifi(context: Context, l: String, rude: Boolean): String {
        val enable = l.contains("включи") || l.contains("включить")
        val disable = l.contains("выключи") || l.contains("отключи")

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                if (rude) "Открыл настройки Wi-Fi, сам переключи." else "Открыл настройки Wi-Fi."
            } else {
                val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                if (enable) {
                    wifi.isWifiEnabled = true
                    if (rude) "Wi-Fi включил." else "Wi-Fi включён."
                } else if (disable) {
                    wifi.isWifiEnabled = false
                    if (rude) "Wi-Fi выключил." else "Wi-Fi выключен."
                } else {
                    val state = if (wifi.isWifiEnabled) "включён" else "выключен"
                    "Wi-Fi сейчас $state."
                }
            }
        } catch (e: Exception) {
            "Не удалось управлять Wi-Fi: ${e.message}"
        }
    }

    private fun handleBluetooth(context: Context, l: String, rude: Boolean): String {
        val enable = l.contains("включи") || l.contains("включить")
        val disable = l.contains("выключи") || l.contains("отключи")

        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return "Bluetooth на этом устройстве нет."

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                if (rude) "Открыл настройки Bluetooth." else "Открыл настройки Bluetooth."
            } else {
                if (enable) {
                    adapter.enable()
                    if (rude) "Bluetooth включил." else "Bluetooth включён."
                } else if (disable) {
                    adapter.disable()
                    if (rude) "Bluetooth выключил." else "Bluetooth выключен."
                } else {
                    val state = if (adapter.isEnabled) "включён" else "выключен"
                    "Bluetooth сейчас $state."
                }
            }
        } catch (e: Exception) {
            "Не удалось управлять Bluetooth: ${e.message}"
        }
    }

    private fun handleAirplane(context: Context, l: String, rude: Boolean): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (rude) "Открыл настройки режима полёта." else "Открыл настройки авиарежима."
        } catch (e: Exception) {
            "Не удалось открыть настройки: ${e.message}"
        }
    }

    private fun handleMobileData(context: Context, l: String, rude: Boolean): String {
        return try {
            context.startActivity(Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (rude) "Открыл настройки мобильных данных." else "Открыл настройки мобильного интернета."
        } catch (e: Exception) {
            "Не удалось открыть настройки: ${e.message}"
        }
    }
}
