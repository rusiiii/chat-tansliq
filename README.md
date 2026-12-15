# Auditoriya İdarəsi (Android)

## APK-nı necə alırsınız (kompüterdən, 5 dəqiqə)

1. github.com-da pulsuz hesab açın və yeni boş repo yaradın (məsələn `auditoriya-idare`).
2. Bu qovluğun içindəkiləri (`app`, `.github`, `build.gradle.kts` və s.) repoya yükləyin (Add file → Upload files).
3. Repoda **Actions** bölməsinə keçin, "APK yığ" workflow-u avtomatik başlayacaq (və ya "Run workflow" basın).
4. 3–5 dəqiqə sonra bitən işi açın, aşağıda **Artifacts → auditoriya-idare-apk** faylını yükləyin, zipdən çıxarın.
5. `app-debug.apk` faylını telefona göndərin, quraşdırın (Naməlum mənbələrdən quraşdırmağa icazə verin).

## İlk istifadə

1. Telefonda: Ayarlar → Əlçatımlılıq → **Auditoriya İdarəsi** → aktiv edin.
   (Proqram yalnız Instagram tətbiqini görür, parol oxumur.)
2. Proqramda **Excel/CSV** ilə faylı yükləyin (istifadəçi adları istənilən sütunda ola bilər).
3. **Parametrlər**-də say, interval və gündəlik limiti təyin edin.
4. **START** basın. Proqram Instagram-da profili açır və Follow düyməsinə basır.

## Vacib

- Avtomatik follow Instagram-ın istifadə qaydalarına ziddir. Hesabın məhdudlaşdırılması və ya bağlanması riski var.
- Defolt parametrlər ehtiyatlıdır: 30–90 san interval, hər 20 profildən sonra 5 dəq fasilə, gündə 100 limit.
- Instagram "Try again later" kimi xəbərdarlıq göstərərsə, proqram özü dayanır. 5 ardıcıl uğursuzluqda da dayanır.
- Follow düyməsi ekran mətninə görə tapılır (Follow / İzlə / Following və s.). Instagram yeniləməsi bunu pozarsa, `FollowService.kt` içindəki `FOLLOW` və `FOLLOWING` siyahılarına yeni söz əlavə edin.
- İxrac `.csv` formatındadır və Excel-də birbaşa açılır.
