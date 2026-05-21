package com.example.myapplication;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import android.location.LocationManager;
import android.content.Context;
import androidx.appcompat.app.AlertDialog;
import java.util.ArrayList;
import java.util.List;

public class DriverDashboardActivity extends AppCompatActivity {

    private static final int PERMISSION_REQUEST_CODE = 1001;
    private String busNumber;
    private TextView tvBusNumber, tvStatus;
    private EditText etBusNumberManual;
    private Button btnStartTracking, btnLogout;
    private DatabaseReference mDatabase;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_driver_dashboard);

        mDatabase = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference();

        busNumber = getIntent().getStringExtra("busNumber");
        tvBusNumber = findViewById(R.id.tvBusNumber);
        tvStatus = findViewById(R.id.tvStatus);
        etBusNumberManual = findViewById(R.id.etBusNumberManual);
        btnStartTracking = findViewById(R.id.btnStartTracking);
        btnLogout = findViewById(R.id.btnLogout);

        // Monitor connection
        mDatabase.child(".info/connected").addValueEventListener(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean connected = snapshot.getValue(Boolean.class) != null && snapshot.getValue(Boolean.class);
                if (!connected) {
                    tvStatus.setText("Status: Offline - Check Internet");
                    tvStatus.setTextColor(getResources().getColor(android.R.color.holo_red_dark));
                } else {
                    if (tvStatus.getText().toString().contains("Offline")) {
                        tvStatus.setText("Status: Connected");
                        tvStatus.setTextColor(getResources().getColor(android.R.color.darker_gray));
                    }
                }
            }
            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        });

        if (busNumber != null && !busNumber.isEmpty()) {
            etBusNumberManual.setText(busNumber);
            tvBusNumber.setText(busNumber);
            tvBusNumber.setVisibility(View.VISIBLE);
        }

        btnStartTracking.setOnClickListener(v -> {
            String enteredBus = etBusNumberManual.getText().toString().trim();
            if (TextUtils.isEmpty(enteredBus)) {
                etBusNumberManual.setError("Please enter bus number");
                return;
            }
            // Sanitize: Uppercase, trim, and remove all internal spaces
            busNumber = enteredBus.toUpperCase().trim().replaceAll("\\s+", "");
            requestNecessaryPermissions();
        });

        btnLogout.setOnClickListener(v -> {
            stopLocationService();
            FirebaseAuth.getInstance().signOut();
            Intent intent = new Intent(DriverDashboardActivity.this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        });
    }

    private void requestNecessaryPermissions() {
        java.util.List<String> permissions = new java.util.ArrayList<>();
        permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
        permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        java.util.List<String> listPermissionsNeeded = new java.util.ArrayList<>();
        for (String p : permissions) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                listPermissionsNeeded.add(p);
            }
        }

        if (!listPermissionsNeeded.isEmpty()) {
            ActivityCompat.requestPermissions(this, listPermissionsNeeded.toArray(new String[0]), PERMISSION_REQUEST_CODE);
        } else {
            checkBackgroundLocation();
        }
    }

    private void checkBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Background Location Access")
                        .setMessage("This app needs background location access to track the bus even when your screen is off. Please select 'Allow all the time' in the next screen.")
                        .setPositiveButton("OK", (dialog, which) -> {
                            ActivityCompat.requestPermissions(DriverDashboardActivity.this,
                                    new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 1002);
                        })
                        .show();
            } else {
                checkGpsAndStart();
            }
        } else {
            checkGpsAndStart();
        }
    }

    private void checkGpsAndStart() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        boolean gps_enabled = false;
        try {
            gps_enabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch(Exception ex) {}

        if(!gps_enabled) {
            new AlertDialog.Builder(this)
                    .setTitle("GPS Required")
                    .setMessage("Please enable GPS/Location services for precise tracking.")
                    .setPositiveButton("Settings", (dialog, which) -> {
                        startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                    })
                    .setNegativeButton("Cancel", (dialog, which) -> {
                        Toast.makeText(this, "Tracking requires GPS", Toast.LENGTH_SHORT).show();
                    })
                    .show();
        } else {
            startLocationService();
        }
    }

    private void startLocationService() {
        Intent serviceIntent = new Intent(this, LocationService.class);
        serviceIntent.putExtra("busNumber", busNumber);

        if (tvStatus != null) {
            tvStatus.setText("Status: Tracking Active (" + busNumber + ")");
            tvStatus.setTextColor(getResources().getColor(android.R.color.holo_green_dark));
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent);
        } else {
            startService(serviceIntent);
        }
        Toast.makeText(this, "Tracking Started for " + busNumber, Toast.LENGTH_SHORT).show();
    }

    private void stopLocationService() {
        Intent serviceIntent = new Intent(this, LocationService.class);
        stopService(serviceIntent);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean allGranted = true;
            if (grantResults.length > 0) {
                for (int result : grantResults) {
                    if (result != PackageManager.PERMISSION_GRANTED) {
                        allGranted = false;
                        break;
                    }
                }
            } else {
                allGranted = false;
            }

            if (allGranted) {
                checkBackgroundLocation();
            } else {
                Toast.makeText(this, "Permissions required for tracking", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == 1002) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                checkGpsAndStart();
            } else {
                Toast.makeText(this, "Background permission denied. Tracking might stop when app is closed.", Toast.LENGTH_LONG).show();
                checkGpsAndStart();
            }
        }
    }
}