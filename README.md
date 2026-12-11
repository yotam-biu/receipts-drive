# קבלות ל-Drive

אפליקציית אנדרואיד קטנה: מצלמים קבלה (או בוחרים מהגלריה / משתפים אליה תמונה) והיא עולה ל-Google Drive
לתיקייה `קבלות/YYYY-MM`. אפשר להוסיף תיאור קצר שנכנס לשם הקובץ (`2026-12-11_14-30-05_סופר_120.jpg`).

- חבילה: `com.yotam.receipts`
- הרשאה: `drive.file` בלבד — האפליקציה רואה רק קבצים ותיקיות שהיא עצמה יצרה.
- כל push ל-`main` בונה APK חתום ומפרסם GitHub Release (`v1.0.<מספר הרצה>`).

## הגדרה חד-פעמית ב-Google Cloud

1. [console.cloud.google.com](https://console.cloud.google.com) → פרויקט חדש (למשל `Receipts`).
2. **APIs & Services → Library** → לחפש **Google Drive API** → **Enable**.
3. **Google Auth Platform** (או OAuth consent screen):
   - Branding: שם אפליקציה + מייל.
   - Audience: **External**. מומלץ ללחוץ **Publish app** (מצב Production) — `drive.file` היא הרשאה לא-רגישה
     ולא צריך אימות של גוגל; במצב Testing ההרשאה פגה כל 7 ימים. אם נשארים ב-Testing, להוסיף את המייל שלך כ-Test user.
4. **Clients → Create client → Android**:
   - Package name: `com.yotam.receipts`
   - SHA-1: `95:73:1F:F1:CE:70:A5:F1:8B:03:E8:0C:10:2F:41:45:18:C7:FB:D3`

אין צורך להכניס שום מפתח לקוד — גוגל מזהה את האפליקציה לפי שם החבילה וטביעת החתימה.

## התקנה ועדכונים בטלפון (Obtainium)

1. להתקין [Obtainium](https://github.com/ImranR98/Obtainium/releases) (קובץ APK מה-Releases שלו).
2. ב-Obtainium: **Add App** → להדביק `https://github.com/yotam-biu/receipts-drive` → **Add** → **Install**.
3. מעכשיו Obtainium בודק עדכונים ב-GitHub Releases ומתקין גרסה חדשה בלחיצה.

אפשר גם להוריד ידנית את ה-APK מעמוד ה-[Releases](https://github.com/yotam-biu/receipts-drive/releases).

## חתימה

ה-APK נחתם ב-CI עם keystore שנשמר ב-GitHub Secrets
(`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
העותק המקורי נמצא מחוץ לריפו ב-`~/.android-keys/` — **לגבות אותו**: בלי אותו מפתח אי אפשר לעדכן את האפליקציה
המותקנת, וגם ה-SHA-1 ב-Google Cloud קשור אליו.
