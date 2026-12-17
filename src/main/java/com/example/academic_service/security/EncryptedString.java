package com.example.academic_service.security;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Put {@code @Convert(converter = EncryptedString.class)} on a field to store it encrypted. Such a column can't be searched in SQL. */
@Converter
public class EncryptedString implements AttributeConverter<String, String> {

    @Override
    public String convertToDatabaseColumn(String value) {
        return FieldCipher.encrypt(value);
    }

    @Override
    public String convertToEntityAttribute(String stored) {
        return FieldCipher.decrypt(stored);
    }
}
