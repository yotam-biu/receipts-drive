package com.yotam.receipts

import android.accounts.Account
import android.app.Activity
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DriveAuth(private val activity: Activity) {

    private val signInClient by lazy {
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DRIVE_FILE_SCOPE))
            .build()
        GoogleSignIn.getClient(activity, options)
    }

    fun signInIntent(): Intent = signInClient.signInIntent

    fun lastAccount(): GoogleSignInAccount? = GoogleSignIn.getLastSignedInAccount(activity)

    fun accountFromSignInIntent(data: Intent?): GoogleSignInAccount {
        return GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
    }

    suspend fun accessTokenFor(account: GoogleSignInAccount): TokenResult {
        val googleAccount = account.account
            ?: return TokenResult.Failed("לא נבחר חשבון Google")
        return accessTokenFor(googleAccount)
    }

    suspend fun accessTokenFor(account: Account): TokenResult = withContext(Dispatchers.IO) {
        try {
            val token = GoogleAuthUtil.getToken(activity, account, "oauth2:$DRIVE_FILE_SCOPE")
            if (token.isNullOrBlank()) TokenResult.Failed("אסימון ריק מ-Google")
            else TokenResult.Success(token)
        } catch (e: UserRecoverableAuthException) {
            TokenResult.NeedsUserConsent(e.intent)
        } catch (e: Exception) {
            TokenResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun signOut() {
        signInClient.signOut()
    }

    sealed class TokenResult {
        data class Success(val token: String) : TokenResult()
        data class NeedsUserConsent(val intent: Intent?) : TokenResult()
        data class Failed(val message: String) : TokenResult()
    }

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    }
}
