-- Task 41: cheque OCR (account / IFSC / holder name read from a cheque image) and FRMS fraud screening as KYC checks.
alter table los_kyc_verification drop constraint los_kyc_verification_check_type_check;
alter table los_kyc_verification add constraint los_kyc_verification_check_type_check
    check (check_type in ('PAN','UPI_NAME','PENNY_DROP','IFSC','AADHAAR_OTP','CKYC','CHEQUE_OCR','FRMS'));
