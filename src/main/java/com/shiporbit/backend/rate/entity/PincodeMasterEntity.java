package com.shiporbit.backend.rate.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * SO_PINCODE_MASTER (V22): pincode -> district (CITY_CODE) and state. Location only, no serviceability.
 * Read-only from the application; rows come from Flyway (V23, generated).
 */
@Entity
@Table(name = "SO_PINCODE_MASTER")
@Getter
@Setter
@NoArgsConstructor
public class PincodeMasterEntity {

    @Id
    @Column(name = "PINCODE", nullable = false, length = 6)
    private String pincode;

    @Column(name = "CITY_CODE", nullable = false, length = 30)
    private String cityCode;

    @Column(name = "STATE_ID", nullable = false)
    private Integer stateId;

    @Column(name = "SOURCE", nullable = false, length = 30)
    private String source;
}
