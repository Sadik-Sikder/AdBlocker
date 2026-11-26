package com.adblocker

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import com.adblocker.specs.NativeAdBlockerSpec
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext

/** Implements specs/NativeAdBlocker.ts for the React Native screen. */
class AdBlockerModule(private val context: ReactApplicationContext) :
  NativeAdBlockerSpec(context), ActivityEventListener {

  companion object {
    private const val VPN_PERMISSION_REQUEST = 4711
  }

  private var pendingStart: Promise? = null

  init {
    context.addActivityEventListener(this)
  }

  override fun start(promise: Promise) {
    // Android shows its "Connection request" dialog the first time an app creates a VPN.
    val consent = VpnService.prepare(context)
    if (consent == null) {
      startService()
      promise.resolve(true)
      return
    }

    val activity = context.currentActivity
    if (activity == null) {
      promise.reject("NO_ACTIVITY", "The app must be open to ask for VPN permission.")
      return
    }
    pendingStart?.resolve(false)
    pendingStart = promise
    activity.startActivityForResult(consent, VPN_PERMISSION_REQUEST)
  }

  override fun stop() {
    AdBlockVpnService.requestStop(context)
  }

  override fun isRunning(): Boolean = AdBlockVpnService.isRunning

  override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
    if (requestCode != VPN_PERMISSION_REQUEST) return
    val promise = pendingStart ?: return
    pendingStart = null
    if (resultCode == Activity.RESULT_OK) {
      startService()
      promise.resolve(true)
    } else {
      promise.resolve(false)
    }
  }

  override fun onNewIntent(intent: Intent) = Unit

  override fun invalidate() {
    context.removeActivityEventListener(this)
    pendingStart?.resolve(false)
    pendingStart = null
    super.invalidate()
  }

  private fun startService() {
    AdBlockVpnService.requestStart(context)
  }
}
