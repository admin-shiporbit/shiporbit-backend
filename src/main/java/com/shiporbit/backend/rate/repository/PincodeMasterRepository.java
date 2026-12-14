package com.shiporbit.backend.rate.repository;

import com.shiporbit.backend.rate.entity.PincodeMasterEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/** SO_PINCODE_MASTER by pincode (primary key). */
public interface PincodeMasterRepository extends JpaRepository<PincodeMasterEntity, String> {
}
