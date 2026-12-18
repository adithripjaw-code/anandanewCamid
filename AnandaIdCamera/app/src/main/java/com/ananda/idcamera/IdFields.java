package com.ananda.idcamera;

/** What was read from one or more ID photos. */
final class IdFields {
    String idType = "";
    String idNumber = "";
    String name = "";
    String nameTamil = "";
    String address = "";
    String addressTamil = "";
    String dob = "";
    String gender = "";
    boolean numberVerified;   // Aadhaar number passed the Verhoeff check

    /** Fill blanks of this record from another one (earlier photos win). */
    void mergeFrom(IdFields o) {
        if (o == null) return;
        if (idType.isEmpty() || (idType.equals("ID") && !o.idType.isEmpty())) idType = o.idType;
        if (idNumber.isEmpty() || (!numberVerified && o.numberVerified)) { idNumber = o.idNumber; numberVerified = o.numberVerified; }
        if (name.isEmpty()) name = o.name;
        if (nameTamil.isEmpty()) nameTamil = o.nameTamil;
        if (address.isEmpty() || (o.address.length() > address.length() && address.length() < 25)) address = o.address;
        if (addressTamil.isEmpty()) addressTamil = o.addressTamil;
        if (dob.isEmpty()) dob = o.dob;
        if (gender.isEmpty()) gender = o.gender;
    }

    boolean isEmpty() {
        return name.isEmpty() && nameTamil.isEmpty() && address.isEmpty() && addressTamil.isEmpty() && idNumber.isEmpty();
    }
}
