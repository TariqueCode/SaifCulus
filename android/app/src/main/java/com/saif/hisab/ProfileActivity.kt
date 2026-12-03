package com.saif.hisab

import androidx.appcompat.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.saif.hisab.data.SyncResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Profile screen: account header (photo / name / username / member since),
 * all-time stats, and the account actions — edit name, change photo, change
 * password, sync now, log out. Guests see an explanation plus login /
 * register actions instead. Everything degrades silently offline.
 */
class ProfileActivity : BaseActivity() {

    private lateinit var ivProfilePhoto: ImageView
    private lateinit var tvProfileInitial: TextView
    private lateinit var ivProfileGuest: ImageView
    private lateinit var tvProfileName: TextView
    private lateinit var tvProfileUsername: TextView
    private lateinit var tvProfileSince: TextView
    private lateinit var tvProfileBalance: TextView
    private lateinit var tvProfileTxnCount: TextView
    private lateinit var layoutProfileActions: View
    private lateinit var layoutProfileGuest: View
    private lateinit var pbProfileSync: ProgressBar

    private var syncJob: Job? = null

    private val photoPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) onPhotoPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)

        findViewById<MaterialToolbar>(R.id.toolbarProfile)
            .setNavigationOnClickListener { finish() }

        ivProfilePhoto = findViewById(R.id.ivProfilePhoto)
        tvProfileInitial = findViewById(R.id.tvProfileInitial)
        ivProfileGuest = findViewById(R.id.ivProfileGuest)
        tvProfileName = findViewById(R.id.tvProfileName)
        tvProfileUsername = findViewById(R.id.tvProfileUsername)
        tvProfileSince = findViewById(R.id.tvProfileSince)
        tvProfileBalance = findViewById(R.id.tvProfileBalance)
        tvProfileTxnCount = findViewById(R.id.tvProfileTxnCount)
        layoutProfileActions = findViewById(R.id.layoutProfileActions)
        layoutProfileGuest = findViewById(R.id.layoutProfileGuest)
        pbProfileSync = findViewById(R.id.pbProfileSync)

        findViewById<View>(R.id.rowEditName).setOnClickListener { showEditNameDialog() }
        findViewById<View>(R.id.rowChangePhoto).setOnClickListener {
            photoPicker.launch("image/*")
        }
        findViewById<View>(R.id.rowChangePassword).setOnClickListener {
            showChangePasswordDialog()
        }
        findViewById<View>(R.id.rowProfileSync).setOnClickListener { profileSync() }
        findViewById<View>(R.id.rowProfileLogout).setOnClickListener { confirmLogout() }

        findViewById<View>(R.id.btnProfileLogin).setOnClickListener {
            startActivity(
                Intent(this, LoginActivity::class.java)
                    .putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true)
            )
        }
        findViewById<View>(R.id.btnProfileRegister).setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        refreshHeader()

        // Stats come from Room, the same data path as the dashboard.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.observeProfileStats().collect { (balance, count) ->
                    tvProfileBalance.text = balance.formatMoney()
                    tvProfileTxnCount.text = count.toString().localizedDigits()
                }
            }
        }

        // Refresh the cached profile (member-since, name, avatar) from the
        // server; silent when offline.
        if (Session.isLoggedIn()) {
            fetchAndCacheProfile {
                runOnUiThread { refreshHeader() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshHeader()
    }

    // ---------- Header ----------

    private fun refreshHeader() {
        bindAvatarViews(ivProfilePhoto, tvProfileInitial, ivProfileGuest)
        if (Session.isLoggedIn()) {
            layoutProfileActions.visibility = View.VISIBLE
            layoutProfileGuest.visibility = View.GONE
            tvProfileName.text =
                Session.displayName()?.takeIf { it.isNotEmpty() }
                    ?: Session.username().orEmpty()
            val username = Session.username()
            if (!username.isNullOrEmpty()) {
                tvProfileUsername.text = "@$username"
                tvProfileUsername.visibility = View.VISIBLE
            } else {
                tvProfileUsername.visibility = View.GONE
            }
            val since = Session.memberSince()
            if (!since.isNullOrEmpty() && since.length >= 10) {
                tvProfileSince.text = getString(
                    R.string.profile_member_since,
                    since.substring(0, 10).prettyDate()
                )
                tvProfileSince.visibility = View.VISIBLE
            } else {
                tvProfileSince.visibility = View.GONE
            }
        } else {
            layoutProfileActions.visibility = View.GONE
            layoutProfileGuest.visibility = View.VISIBLE
            tvProfileName.text = getString(R.string.guest_mode)
            tvProfileUsername.visibility = View.GONE
            tvProfileSince.visibility = View.GONE
        }
    }

    // ---------- Photo ----------

    private fun onPhotoPicked(uri: Uri) {
        lifecycleScope.launch {
            val jpeg = withContext(Dispatchers.IO) { encodeProfileAvatar(uri) }
            if (jpeg == null) {
                toast(getString(R.string.profile_photo_failed))
                return@launch
            }
            withContext(Dispatchers.IO) { saveProfileAvatar(jpeg) }
            refreshHeader()
            toast(getString(R.string.profile_photo_updated))
            // Upload in the background; the local copy is already in place
            // and a failed upload is silent.
            val token = Session.token() ?: return@launch
            val base64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
            ApiClient.updateProfile(token, null, base64) { _, _, _ -> }
        }
    }

    // ---------- Edit name ----------

    private fun showEditNameDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.hint_name)
            setSingleLine(true)
            setText(Session.displayName().orEmpty())
            setSelection(text.length)
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.profile_edit_name)
            .setView(container)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    toast(getString(R.string.profile_name_empty))
                } else {
                    updateName(name)
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun updateName(name: String) {
        val token = Session.token() ?: return
        ApiClient.updateProfile(token, name, null) { ok, _, error ->
            runOnUiThread {
                if (ok) {
                    Session.saveProfile(name, null, null)
                    refreshHeader()
                    toast(getString(R.string.profile_name_updated))
                } else {
                    toast(error ?: getString(R.string.profile_update_failed))
                }
            }
        }
    }

    // ---------- Change password ----------

    private fun showChangePasswordDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_change_password, null)
        val etCurrent: TextInputEditText = view.findViewById(R.id.etCurrentPassword)
        val etNew: TextInputEditText = view.findViewById(R.id.etNewPassword)
        val etConfirm: TextInputEditText = view.findViewById(R.id.etConfirmPassword)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.profile_change_password)
            .setView(view)
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()
        dialog.setOnShowListener {
            // Validate first; only dismiss on success.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val current = etCurrent.text?.toString().orEmpty()
                val new = etNew.text?.toString().orEmpty()
                val confirm = etConfirm.text?.toString().orEmpty()
                when {
                    current.isEmpty() || new.isEmpty() || confirm.isEmpty() ->
                        toast(getString(R.string.register_empty_fields))
                    new.length < 6 ->
                        toast(getString(R.string.password_too_short))
                    new != confirm ->
                        toast(getString(R.string.password_mismatch))
                    else -> changePassword(current, new, dialog)
                }
            }
        }
        dialog.show()
    }

    private fun changePassword(current: String, new: String, dialog: AlertDialog) {
        val token = Session.token() ?: return
        ApiClient.changePassword(token, current, new) { ok, _, error ->
            runOnUiThread {
                if (ok) {
                    toast(getString(R.string.password_changed))
                    dialog.dismiss()
                } else {
                    toast(
                        when (error) {
                            "wrong_password" -> getString(R.string.error_wrong_password)
                            "weak_password" -> getString(R.string.password_too_short)
                            else -> getString(R.string.password_change_failed)
                        }
                    )
                }
            }
        }
    }

    // ---------- Sync / logout (same entry points as the dashboard) ----------

    private fun profileSync() {
        if (!Session.isLoggedIn() || syncJob?.isActive == true) return
        pbProfileSync.visibility = View.VISIBLE
        syncJob = lifecycleScope.launch {
            val result = repository.syncNow()
            pbProfileSync.visibility = View.GONE
            when (result) {
                is SyncResult.Success -> toast(getString(R.string.sync_done))
                is SyncResult.Failed -> toast(getString(R.string.sync_failed))
                SyncResult.NotLoggedIn -> Unit
            }
        }
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.logout)
            .setMessage(R.string.logout_message)
            .setPositiveButton(R.string.logout) { _, _ -> logout() }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun logout() {
        Session.clear()
        // The cached profile photo belongs to the account that just left.
        profileAvatarFile().delete()
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
