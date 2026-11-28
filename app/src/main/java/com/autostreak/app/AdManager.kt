package com.autostreak.app

import android.app.Activity
import android.content.Context
import android.util.DisplayMetrics
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView

object AdManager {
    // ID Test chuẩn của Google AdMob — thay bằng ID thật của bạn trước khi phát hành rộng rãi
    private const val APP_OPEN_ID = "ca-app-pub-3940256099942544/9257395921"
    private const val BANNER_ID = "ca-app-pub-3940256099942544/9214589741"
    private const val INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712"
    private const val NATIVE_ID = "ca-app-pub-3940256099942544/2247696110"

    private var appOpenAd: AppOpenAd? = null
    private var isLoadingAppOpen = false
    private var isShowingFullScreenAd = false

    private var interstitialAd: InterstitialAd? = null
    private var isLoadingInterstitial = false

    private var currentNativeAd: NativeAd? = null

    fun init(context: Context) {
        if (LicenseManager.isVipNoAds(context)) return
        val appCtx = context.applicationContext
        MobileAds.initialize(appCtx) {
            preloadAppOpen(appCtx)
            preloadInterstitial(appCtx)
        }
    }

    // 1. APP OPEN AD
    fun preloadAppOpen(context: Context) {
        if (LicenseManager.isVipNoAds(context) || isLoadingAppOpen || appOpenAd != null) return
        isLoadingAppOpen = true
        AppOpenAd.load(
            context.applicationContext,
            APP_OPEN_ID,
            AdRequest.Builder().build(),
            object : AppOpenAd.AppOpenAdLoadCallback() {
                override fun onAdLoaded(ad: AppOpenAd) {
                    appOpenAd = ad
                    isLoadingAppOpen = false
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    appOpenAd = null
                    isLoadingAppOpen = false
                }
            }
        )
    }

    fun showAppOpenIfAvailable(activity: Activity) {
        if (LicenseManager.isVipNoAds(activity) || isShowingFullScreenAd) return
        val ad = appOpenAd ?: run {
            preloadAppOpen(activity)
            return
        }
        isShowingFullScreenAd = true
        appOpenAd = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                isShowingFullScreenAd = false
                preloadAppOpen(activity)
            }
            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isShowingFullScreenAd = false
                preloadAppOpen(activity)
            }
        }
        ad.show(activity)
    }

    // 2. ADAPTIVE BANNER AD (Ghim đáy màn hình, không che nút bấm)
    fun bindAdaptiveBanner(activity: Activity, container: ViewGroup) {
        if (LicenseManager.isVipNoAds(activity)) {
            container.removeAllViews()
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        container.removeAllViews()

        val displayMetrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay.getMetrics(displayMetrics)
        val adWidth = (displayMetrics.widthPixels / displayMetrics.density).toInt().coerceAtLeast(320)
        val adSize = AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, adWidth)

        val adView = AdView(activity).apply {
            adUnitId = BANNER_ID
            setAdSize(adSize)
        }
        container.addView(adView)
        adView.loadAd(AdRequest.Builder().build())
    }

    // 3. NATIVE AD (Thẻ giao diện tối đồng bộ UI)
    fun bindNativeAd(activity: Activity, container: ViewGroup) {
        if (LicenseManager.isVipNoAds(activity)) {
            currentNativeAd?.destroy()
            currentNativeAd = null
            container.removeAllViews()
            container.visibility = View.GONE
            return
        }
        val adLoader = AdLoader.Builder(activity, NATIVE_ID)
            .forNativeAd { nativeAd ->
                if (activity.isDestroyed || activity.isFinishing || LicenseManager.isVipNoAds(activity)) {
                    nativeAd.destroy()
                    return@forNativeAd
                }
                currentNativeAd?.destroy()
                currentNativeAd = nativeAd

                val adView = LayoutInflater.from(activity)
                    .inflate(R.layout.layout_native_ad_luxury, container, false) as NativeAdView
                populateNativeAdView(nativeAd, adView)
                container.removeAllViews()
                container.addView(adView)
                container.visibility = View.VISIBLE
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) {
                    container.visibility = View.GONE
                }
            })
            .build()
        adLoader.loadAd(AdRequest.Builder().build())
    }

    private fun populateNativeAdView(nativeAd: NativeAd, adView: NativeAdView) {
        val headlineView = adView.findViewById<TextView>(R.id.ad_headline)
        val bodyView = adView.findViewById<TextView>(R.id.ad_body)
        val ctaView = adView.findViewById<Button>(R.id.ad_call_to_action)
        val iconView = adView.findViewById<ImageView>(R.id.ad_app_icon)

        adView.headlineView = headlineView
        adView.bodyView = bodyView
        adView.callToActionView = ctaView
        adView.iconView = iconView

        headlineView.text = nativeAd.headline
        bodyView.text = nativeAd.body ?: "Tài trợ • Nâng cấp VIP để ẩn toàn bộ quảng cáo"
        ctaView.text = nativeAd.callToAction ?: "Xem"

        val icon = nativeAd.icon
        if (icon != null) {
            iconView.setImageDrawable(icon.drawable)
            iconView.visibility = View.VISIBLE
        } else {
            iconView.visibility = View.GONE
        }
        adView.setNativeAd(nativeAd)
    }

    // 4. INTERSTITIAL AD (Chèn sau thao tác kích hoạt hoặc quét danh sách)
    fun preloadInterstitial(context: Context) {
        if (LicenseManager.isVipNoAds(context) || isLoadingInterstitial || interstitialAd != null) return
        isLoadingInterstitial = true
        InterstitialAd.load(
            context.applicationContext,
            INTERSTITIAL_ID,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitialAd = ad
                    isLoadingInterstitial = false
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitialAd = null
                    isLoadingInterstitial = false
                }
            }
        )
    }

    fun showInterstitial(activity: Activity, onComplete: () -> Unit) {
        if (LicenseManager.isVipNoAds(activity) || isShowingFullScreenAd) {
            onComplete()
            return
        }
        val ad = interstitialAd
        if (ad == null || activity.isFinishing || activity.isDestroyed) {
            preloadInterstitial(activity)
            onComplete()
            return
        }
        isShowingFullScreenAd = true
        interstitialAd = null
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                isShowingFullScreenAd = false
                preloadInterstitial(activity)
                onComplete()
            }
            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isShowingFullScreenAd = false
                preloadInterstitial(activity)
                onComplete()
            }
        }
        ad.show(activity)
    }

    fun destroyAllAds() {
        currentNativeAd?.destroy()
        currentNativeAd = null
        appOpenAd = null
        interstitialAd = null
    }
}