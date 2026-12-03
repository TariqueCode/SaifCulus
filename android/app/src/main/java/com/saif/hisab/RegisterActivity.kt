package com.saif.hisab

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.textfield.TextInputEditText

class RegisterActivity : BaseActivity() {

    private lateinit var etName: TextInputEditText
    private lateinit var etUsername: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var btnRegister: Button
    private lateinit var pbRegister: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        // Top row: back affordance + the same mode cycle button as login.
        val btnBack: ImageButton = findViewById(R.id.btnBack)
        btnBack.setOnClickListener { finish() }
        bindModeCycleButton(findViewById(R.id.btnMode))

        etName = findViewById(R.id.etName)
        etUsername = findViewById(R.id.etUsername)
        etPassword = findViewById(R.id.etPassword)
        btnRegister = findViewById(R.id.btnRegister)
        pbRegister = findViewById(R.id.pbRegister)
        val tvLogin: TextView = findViewById(R.id.tvLogin)

        btnRegister.setOnClickListener { doRegister() }
        tvLogin.setOnClickListener { finish() }
    }

    private fun doRegister() {
        val name = etName.text?.toString()?.trim().orEmpty()
        val username = etUsername.text?.toString()?.trim().orEmpty()
        val password = etPassword.text?.toString().orEmpty()
        if (name.isEmpty() || username.isEmpty() || password.isEmpty()) {
            toast(getString(R.string.register_empty_fields))
            return
        }
        if (password.length < 6) {
            toast(getString(R.string.password_too_short))
            return
        }
        setLoading(true)
        ApiClient.register(name, username, password) { ok, _, error ->
            runOnUiThread {
                setLoading(false)
                if (ok) {
                    toast(getString(R.string.register_success))
                    finish()
                } else {
                    toast(error ?: getString(R.string.register_failed))
                }
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        pbRegister.visibility = if (loading) View.VISIBLE else View.GONE
        btnRegister.isEnabled = !loading
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
