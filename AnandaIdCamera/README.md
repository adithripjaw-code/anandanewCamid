# Ananda ID Camera (Android) — build & setup

Reads text with **PaddleOCR PP-OCRv5** (English + Tamil models on ONNX Runtime; Tesseract as fallback). Photographs Aadhaar / Voter ID / Driving Licence / PAN / Passport (front and back), reads the QR code and the
text (English **and Tamil**), and sends photos + details to the Ananda FDMS desktop app over the USB cable.

## 1. Build the APK (once, on the PC)
1. Install **Android Studio** (free). Open this folder (`AnandaIdCamera`) with *Open*. Let it sync (needs internet once).
2. **Tamil OCR data** – put these two files in `app/src/main/assets/tessdata/` (download them from a browser):
   - https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata
   - https://github.com/tesseract-ocr/tessdata_fast/raw/main/tam.traineddata

   (Optional: if you skip this, the phone downloads them itself the first time it has internet. For better Tamil
   accuracy on a faster phone use the files from `tessdata_best` instead — same file names, larger.)
3. *Build ▸ Build Bundle(s)/APK(s) ▸ Build APK(s)*. Copy `app/build/outputs/apk/debug/app-debug.apk` to the phone and install it
   (allow “install unknown apps”).

## 2. Connect the phone to the PC (cable)
**Option A – USB tethering (no extra software):** plug the phone in → Phone *Settings ▸ Network ▸ Hotspot & tethering ▸ USB tethering* ON.
The app finds the PC by itself.

**Option B – adb reverse:** enable *Developer options ▸ USB debugging*, install Android “platform-tools” on the PC and run
`adb reverse tcp:8787 tcp:8787` once after plugging in. Works even where the firewall blocks tethering.

If Windows asks about the firewall when FDMS starts, allow **Private and Public**. (Or, in an Administrator cmd:
`netsh advfirewall firewall add rule name="Ananda FDMS Phone" dir=in action=allow protocol=TCP localport=8787`)

## 3. Pair once
FDMS ▸ *Settings ▸ Phone Camera* shows a 6-digit code. Open the phone app, type it when asked. The code works once.

## 4. Use
Open the check-in/reservation form on the PC, photograph the **front**, then the **back** (many cards have the address there),
press **Send to PC**. A panel appears on the PC with the photo(s), name, address and ID number — and it fills the open form.
If the card has a QR (Aadhaar), the QR data is used (most reliable); otherwise the printed text is read.
Tamil name/address, when found, are offered with “Use Tamil name/address”.
Photos are saved on the PC in `Documents\Ananda Lodge\ID Photos`.
