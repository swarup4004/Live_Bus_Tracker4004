package com.example.myapplication;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;

import java.util.HashMap;
import java.util.Map;

public class RegisterDriverActivity extends AppCompatActivity {

    private EditText etEmail, etPassword, etBusNumber;
    private Button btnRegister;
    private FirebaseAuth mAuth;
    private DatabaseReference mDatabase;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_register_driver);

        mAuth = FirebaseAuth.getInstance();
        mDatabase = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference();

        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        etBusNumber = findViewById(R.id.etBusNumber);
        btnRegister = findViewById(R.id.btnRegister);

        btnRegister.setOnClickListener(v -> registerDriver());
    }

    private String normalizeBusNumber(String bus) {
        if (bus == null) return "";
        return bus.toUpperCase().trim().replaceAll("\\s+", "");
    }

    private void registerDriver() {
        String email = etEmail.getText().toString().trim();
        String password = etPassword.getText().toString().trim();
        String busNumber = etBusNumber.getText().toString().trim();

        if (TextUtils.isEmpty(email)) {
            etEmail.setError("Email is required");
            return;
        }

        if (TextUtils.isEmpty(password)) {
            etPassword.setError("Password is required");
            return;
        }

        if (password.length() < 6) {
            etPassword.setError("Password must be at least 6 characters");
            return;
        }

        if (TextUtils.isEmpty(busNumber)) {
            etBusNumber.setError("Bus number is required");
            return;
        }

        final String finalBusNumber = normalizeBusNumber(busNumber);

        mAuth.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener(this, task -> {
                    if (task.isSuccessful()) {
                        String userId = mAuth.getCurrentUser().getUid();
                        saveDriverData(userId, email, finalBusNumber);
                    } else {
                        Toast.makeText(RegisterDriverActivity.this, "Registration failed: " + task.getException().getMessage(),
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void saveDriverData(String userId, String email, String busNumber) {
        Map<String, Object> driverData = new HashMap<>();
        driverData.put("email", email);
        driverData.put("busNumber", busNumber);
        driverData.put("role", "driver");

        mDatabase.child("users").child(userId).setValue(driverData)
                .addOnCompleteListener(task -> {
                    if (task.isSuccessful()) {
                        Toast.makeText(RegisterDriverActivity.this, "Driver registered successfully!", Toast.LENGTH_SHORT).show();
                        startActivity(new Intent(RegisterDriverActivity.this, MainActivity.class));
                        finish();
                    } else {
                        Toast.makeText(RegisterDriverActivity.this, "Failed to save data: " + task.getException().getMessage(),
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }
}