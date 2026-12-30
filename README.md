# Dozum – ilaç hatırlatıcı (Android 8.0 ve üstü)

## Telefona kurma (Android Studio ile)
1. Android Studio'yu kur, **Open** ile bu klasörü aç. İlk açılışta gerekli parçaları kendisi indirir.
2. **Build > Build App Bundle(s) / APK(s) > Build APK(s)** seç.
3. Oluşan `app/build/outputs/apk/debug/app-debug.apk` dosyasını telefona gönderip aç. Telefon "bilinmeyen uygulama" izni isteyebilir.

Android Studio istemiyorsan: klasörü özel (private) bir GitHub deposuna yükle. **Actions** sekmesindeki "APK" işi dosyayı derler, işin sayfasından indirirsin.

## İlk açılışta
- Bildirim iznini ver.
- Ayarlar > "Bildirimler güvenilir mi?" bölümünde üç satır da "Tamam" olsun, sonra deneme bildirimi gönder.
- Xiaomi, Huawei, Oppo, Vivo gibi telefonlarda "Otomatik başlatma"yı da aç.

## Bilinmesi gerekenler
- Stok yalnızca "Aldım" dediğin dozlarda düşer. İşaretlenmeyen dozlar 3 gün boyunca Bugün ekranında sorulur.
- Telefon yeniden başlatılınca hatırlatmalar, ekran kilidi ilk kez açıldıktan sonra çalışır.
- Güncelleme kurarken aynı bilgisayarda derle; farklı bilgisayarın APK'sı eskisinin üstüne kurulmaz. Önce yedek al.
- Dozum tıbbi tavsiye vermez.

## Kod
- `Core.java`: doz planı, stok, bildirim zamanları (Android'den bağımsız; testler `CoreTest.java`)
- `Store.java`: telefondaki kayıt dosyası
- `AlarmReceiver.java`, `SystemReceiver.java`, `Notifier.java`: alarm ve bildirimler
- `assets/index.html`: ekranlar
