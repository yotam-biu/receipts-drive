# קרדיט יומי

אפליקציית אנדרואיד לניהול הוצאות יומיות:

- לכל תקציב (קרדיט, דלק, בריאות, חופשה) אפשר לבחור בנפרד תקופה יומית, שבועית או חודשית; יתרה שלא נוצלה עוברת לתקופה הבאה
- רושמים הוצאה עם סכום והערה — הוצאת קרדיט יורדת מתקציב הקרדיט, הוצאת דלק מתקציב הדלק, הוצאת בריאות מתקציב הבריאות
- תקציב **חופשה** — אפשר גם להשאיר אותו כקופה חד־פעמית
- הסכומים ותקופת התקציב מוגדרים באפליקציה (`⚙`) ונשמרים רק בטלפון / Drive
- לחיצה על הוצאה פותחת עריכה: סכום, הערה, העברה לקטגוריה אחרת או מחיקה
- סנכרון ל-**Google Drive** (תיקייה `קרדיט יומי`: `credit-data.json` + `הוצאות.csv`)
- כפתור עדכון (`↻`) מוריד ומתקין מ-GitHub Releases

- חבילה: `com.yotam.receipts`
- כל push ל-`main` בונה APK חתום ומפרסם GitHub Release (`v1.0.<מספר הרצה>`)

## הגדרה חד-פעמית ב-Google Cloud (חובה לסנכרון Drive)

בלי השלבים האלה הסנכרון **לא יעבוד** (בחירת חשבון ואז כלום / שגיאה 10).

1. [console.cloud.google.com](https://console.cloud.google.com) → פרויקט חדש (או קיים).
2. **APIs & Services → Library** → **Google Drive API** → **Enable**.
3. **Google Auth Platform / OAuth consent screen**:
   - User type: **External**
   - למלא שם אפליקציה + מייל
   - מומלץ **Publish app**. אם נשארים ב-Testing — להוסיף את המייל שלך כ-Test user.
4. **Clients → Create client → Android**:
   - Package name: `com.yotam.receipts`
   - SHA-1: `95:73:1F:F1:CE:70:A5:F1:8B:03:E8:0C:10:2F:41:45:18:C7:FB:D3`
     (אם האפליקציה מציגה SHA-1 אחר אחרי כשל — להשתמש בזה שמוצג על המסך)

אחרי השמירה לחכות דקה-שתיים, ואז באפליקציה: **סנכרן ל-Google Drive**.

## עדכונים בטלפון

לחץ `↻` באפליקציה → אם יש גרסה חדשה → **התקן**.  
(פעם ראשונה: לאשר התקנות ממקור «קרדיט יומי».)

אפשר גם דרך [Obtainium](https://github.com/ImranR98/Obtainium/releases) עם  
`https://github.com/yotam-biu/receipts-drive`.

## חתימה

ה-APK נחתם ב-CI עם keystore ב-GitHub Secrets.  
העותק המקורי ב-`~/.android-keys/` — **לגבות אותו**.
