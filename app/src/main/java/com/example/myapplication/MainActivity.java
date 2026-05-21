package com.example.myapplication;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

import androidx.appcompat.app.AppCompatActivity;

import com.google.firebase.auth.FirebaseAuth;

public class MainActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        
        if (FirebaseAuth.getInstance().getCurrentUser() == null) {
            startActivity(new Intent(MainActivity.this, LoginActivity.class));
            finish();
            return;
        }

        // Simple selection - No database connection needed here
        findViewById(R.id.btnSelectStudent).setOnClickListener(v -> {
            startActivity(new Intent(MainActivity.this, StudentDashboardActivity.class));
        });

        findViewById(R.id.btnSelectDriver).setOnClickListener(v -> {
            startActivity(new Intent(MainActivity.this, DriverDashboardActivity.class));
        });

        findViewById(R.id.btnLoadingLogout).setOnClickListener(v -> {
            FirebaseAuth.getInstance().signOut();
            startActivity(new Intent(MainActivity.this, LoginActivity.class));
            finish();
        });
    }
}