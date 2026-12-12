# קרדיט יומי

אפליקציית אנדרואיד פשוטה לניהול הוצאות יומיות:

- כל יום מתווספים **120 ₪**; יתרה שלא נוצלה עוברת ליום הבא (`שארית + 120`)
- רושמים הוצאה עם סכום והערה — הסכום יורד מהקרדיט
- התיעוד נשמר **רק במכשיר** (אין סנכרון ל-Drive)
- כפתור עדכון (`↻`) בפינה למעלה משמאל בודק ב-GitHub, מוריד ומתקין לבד (פעם אחת צריך לאשר התקנות מאפליקציה זו)

- חבילה: `com.yotam.receipts`
- כל push ל-`main` בונה APK חתום ומפרסם GitHub Release (`v1.0.<מספר הרצה>`)

## התקנה ועדכונים

### דרך Obtainium (מומלץ)

1. להתקין [Obtainium](https://github.com/ImranR98/Obtainium/releases) — קובץ `app-arm64-v8a-release.apk`.
2. Add App → `https://github.com/yotam-biu/receipts-drive` → Install.
3. כשיש גרסה חדשה, Obtainium מציע לעדכן. אפשר גם מהאפליקציה עצמה: **בדוק עדכון**.

### ידני

להוריד את ה-APK מעמוד ה-[Releases](https://github.com/yotam-biu/receipts-drive/releases) ולהתקין מעל הגרסה הקודמת.

## חתימה

ה-APK נחתם ב-CI עם keystore ב-GitHub Secrets.
העותק המקורי ב-`~/.android-keys/` — **לגבות אותו**.
