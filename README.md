# קרדיט יומי

אפליקציית אנדרואיד לניהול הוצאות יומיות:

- כל יום מתווספים **120 ₪**; יתרה שלא נוצלה עוברת ליום הבא (`שארית + 120`)
- רושמים הוצאה עם סכום והערה — הסכום יורד מהקרדיט
- סנכרון ל-**Google Drive** (תיקייה `קרדיט יומי`: `credit-data.json` + `הוצאות.csv`)
- כפתור עדכון (`↻`) מוריד ומתקין מ-GitHub Releases

- חבילה: `com.yotam.receipts`
- כל push ל-`main` בונה APK חתום ומפרסם GitHub Release (`v1.0.<מספר הרצה>`)

## הגדרה חד-פעמית ב-Google Cloud (חובה לסנכרון Drive)

1. [console.cloud.google.com](https://console.cloud.google.com) → פרויקט חדש.
2. **APIs & Services → Library** → **Google Drive API** → Enable.
3. **Google Auth Platform / OAuth consent screen**: External. מומלץ Publish app.
4. **Clients → Create client → Android**:
   - Package name: `com.yotam.receipts`
   - SHA-1: `95:73:1F:F1:CE:70:A5:F1:8B:03:E8:0C:10:2F:41:45:18:C7:FB:D3`

בלי זה, לחיצה על «סנכרן ל-Google Drive» תיכשל עם הודעת רישום.

## עדכונים בטלפון

לחץ `↻` באפליקציה → אם יש גרסה חדשה → **התקן**.  
(פעם ראשונה: לאשר התקנות ממקור «קרדיט יומי».)

אפשר גם דרך [Obtainium](https://github.com/ImranR98/Obtainium/releases) עם  
`https://github.com/yotam-biu/receipts-drive`.

## חתימה

ה-APK נחתם ב-CI עם keystore ב-GitHub Secrets.  
העותק המקורי ב-`~/.android-keys/` — **לגבות אותו**.
