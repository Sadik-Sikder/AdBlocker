package com.adblocker

import com.adblocker.specs.NativeAdBlockerSpec
import com.facebook.react.BaseReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.module.model.ReactModuleInfo
import com.facebook.react.module.model.ReactModuleInfoProvider

/** Registers AdBlockerModule with React Native (added in MainApplication). */
class AdBlockerPackage : BaseReactPackage() {

  override fun getModule(name: String, reactContext: ReactApplicationContext): NativeModule? =
    if (name == NativeAdBlockerSpec.NAME) AdBlockerModule(reactContext) else null

  override fun getReactModuleInfoProvider() = ReactModuleInfoProvider {
    mapOf(
      NativeAdBlockerSpec.NAME to
        ReactModuleInfo(
          name = NativeAdBlockerSpec.NAME,
          className = NativeAdBlockerSpec.NAME,
          canOverrideExistingModule = false,
          needsEagerInit = false,
          isCxxModule = false,
          isTurboModule = true,
        )
    )
  }
}
