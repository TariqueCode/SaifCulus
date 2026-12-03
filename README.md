# SaifCulus (Daily Hisab)

প্রতিদিনের আয়-ব্যয়ের হিসাব রাখার জন্য একটি সহজ, প্রফেশনাল Android অ্যাপ। ডাটা ক্লাউডে থাকে — ইউজারনেম ও পাসওয়ার্ড দিয়ে অ্যাকাউন্ট খুলে লগইন করলেই যেকোনো ফোন থেকে নিজের হিসাব দেখা যায়।

## ডাউনলোড

সর্বশেষ APK পাওয়া যাবে এই রিপোজিটরির **Releases** পেজে, `latest` ট্যাগে:

```
https://github.com/<your-username>/hisab-app/releases/tag/latest
```

APK ডাউনলোড করে Android ফোনে ইনস্টল করুন (প্রয়োজনে "Install unknown apps" অনুমতি দিন)।

## ফিচার

- ইউজারনেম + পাসওয়ার্ড দিয়ে রেজিস্টার ও লগইন (টোকেন-ভিত্তিক সেশন, অটো-লগইন)
- ড্যাশবোর্ড: সর্বমোট ব্যালান্স, মাসভিত্তিক আয় ও ব্যয়, ক্যাটাগরি অনুযায়ী সারসংক্ষেপ
- মাস বদলে আগের/পরের মাসের হিসাব দেখা (আগের / পরের বাটন)
- তারিখ অনুযায়ী গোছানো লেনদেনের তালিকা, টান দিয়ে রিফ্রেশ (pull-to-refresh)
- আয়/ব্যয় যোগ করা: পরিমাণ, ক্যাটাগরি, নোট, তারিখ
- লেনদেনের উপর লম্বা চাপ দিয়ে মুছে ফেলা (নিশ্চিতকরণসহ)
- সব ডাটা সার্ভারে (MySQL) — ফোন বদলালেও হিসাব থেকে যায়

## প্রযুক্তি

- **Android অ্যাপ:** Native Kotlin, Material 3, minSdk 26 / targetSdk 34
- **নেটওয়ার্ক:** OkHttp — REST API (`https://hisab.fuelfreepowerplant.com/api/`)
- **ব্যাকএন্ড:** PHP + MySQL (cPanel হোস্টিং), `api/` ফোল্ডারে

## বিল্ড

GitHub-এ `main` ব্রাঞ্চে push করলেই **GitHub Actions** (`gradle assembleDebug`) দিয়ে APK তৈরি হয়ে যায় এবং `latest` রিলিজে যুক্ত হয়। লোকালে বিল্ড করতে চাইলে (Gradle wrapper ছাড়া, সিস্টেম Gradle দিয়ে):

```bash
cd android
gradle assembleDebug
```

## প্রজেক্ট গঠন

```
hisab-app/
├── .github/workflows/build.yml   # GitHub Actions: APK বিল্ড + রিলিজ
├── api/                          # PHP + MySQL ব্যাকএন্ড
└── android/                      # Android অ্যাপ (Kotlin)
    ├── settings.gradle.kts
    ├── build.gradle.kts
    └── app/
        └── src/main/java/com/saif.hisab/
            ├── LoginActivity.kt
            ├── RegisterActivity.kt
            ├── MainActivity.kt
            ├── AddTransactionActivity.kt
            ├── ApiClient.kt
            ├── Session.kt
            ├── Models.kt
            ├── Utils.kt
            ├── TransactionAdapter.kt
            └── CategoryAdapter.kt
```
