# Road Surface Anomaly & Pothole Detection Pipeline

An end-to-end Machine Learning pipeline for real-time road condition monitoring and pothole detection using vehicle IMU (Inertial Measurement Unit) telemetry and spatial GPS coordinates.

---

## Executive Summary

Road infrastructure monitoring traditionally relies on costly manual inspections. This project implements an automated, data-driven system that leverages dynamic vehicle sensor telemetry (3-axis Accelerometer, 3-axis Gyroscope, Speed, GPS) to classify road conditions and pinpoint anomalies in real time.

By transforming raw high-frequency signal logs into domain-specific vibration intensity features, the pipeline achieves an Accuracy of 80.90% and an ROC-AUC Score of 0.8996 using an XGBoost Classifier.

---

## Dataset Architecture

The project processes smartphone/IoT sensor logs structured across drive trips:
* Inertial Measurement Unit (IMU): 3-Axis Linear Acceleration (accelerometerX, Y, Z), 3-Axis Angular Velocity (gyroX, Y, Z).
* Spatial & Kinematic Context: latitude, longitude, speed, and timestamp.
* Ground Truth Annotations: Binary classification target (0: Normal Road Surface, 1: Pothole / Road Anomaly).

---

## Key Pipeline Features

1. Automated File Parsing & Ingestion: Multi-directory traversal and automated sample alignment.
2. Kinematic Feature Engineering:
   * Total Accelerometer Vector Magnitude: accel_mag = sqrt(ax^2 + ay^2 + az^2)
   * Total Gyroscope Vector Magnitude: gyro_mag = sqrt(gx^2 + gy^2 + gz^2)
   * Rolling Window Variance: 10-sample rolling standard deviations (accel_z_std, gyro_mag_std) capturing transient suspension shocks and vehicle body roll/pitch instability.
3. Model Evaluation & Feature Importance Analysis: Stratified dataset partitioning, evaluation via Precision/Recall/ROC-AUC, and feature contribution ranking.
4. Model Export & Artifact Persistence: Serialized model binaries (.joblib) and spatial prediction output logs (.csv).

---

## Model Performance

* Classification Model: XGBoost Classifier
* Overall Accuracy: 80.90%
* ROC-AUC Score: 0.8996
* Normal Road Precision / Recall: 0.80 / 0.86
* Pothole Precision / Recall: 0.82 / 0.75

### Feature Importance Insights
Engineered features—specifically gyro_mag_std (angular velocity variance) and accel_z_std (vertical shock variance)—emerged as primary predictive drivers, outperforming raw directional channels.

---

## Repository Structure

├── data/                       # Sensor logs and raw CSV datasets
├── notebooks/                  # Colab / Jupyter development notebook
├── models/                     # Exported model artifacts (.joblib)
├── output/                     # Spatial prediction logs (.csv)
├── README.md                   # Project documentation
└── requirements.txt            # Python dependencies

---
