# Sidik Suara (v0.2 - ulir)

Aplikasi pengamat suara untuk menyelaraskan mata dengan telinga. Sumber suara: berkas **WAV** (mis. rekaman DbxComp).
Aplikasi Kotlin murni (tanpa kode native), terpasang berdampingan dengan DbxComp.

## Baru di v0.2 (ulir)
- **Capture = rekaman potongan.** Hasil capture tidak hanya pola; potongan rekamannya disimpan dan diputar **berulang** (tombol *Putar: potongan / semua*). Saat **Simpan Peta**, potongan ikut disimpan sebagai `nama.clip.wav` dan ikut kembali saat **Muat Peta**.
- **Tab Spektrogram**: waktu ke samping, frekuensi ke atas (linear), terang = kuat. Pada suara bernada, harmonik tampil sebagai garis sejajar yang mengalir (ulir). Kenop **Kontras** dan **Terang** berperan seperti kontras/kecerahan foto. Tombol *Tampil: setelah EQ / asli* memperlihatkan bahwa EQ hanya mengubah terang garis, bukan letaknya. Ketuk grafik untuk melompat; garis hijau = posisi putar; garis kuning pendek di tepi kiri = frekuensi pita EQ.
- **Kecepatan putar 0,5x - 2x**: nada dan waktu berubah bersamaan (letak dan jarak garis ikut bergeser). Dipakai untuk mencari kecepatan di mana "id" suara patah menurut telinga. Pembacaan dengan interpolasi linear, EQ dipasang sesudahnya.
- Dugaan yang diuji, belum terbukti: id suara ada pada geometri ulir (jarak, lengkung, awal dan akhir), bukan pada warna frekuensinya.
- Belum ada: kenop nada saja / formant saja (rencana v0.3), menggeser titik ulir langsung di grafik.

## Cara pakai
1. **Buka WAV**, putar (▶). Tab **Umum** menampilkan spektrum langsung 20 Hz - 20 kHz: biru = sebelum EQ, hijau = sesudah EQ, ungu = pola tangkapan.
2. **● Capture mulai** lalu **■ Capture selesai** (selama berputar): hasilnya pola rata-rata (dB per Hz). Potongan yang hampir hening (di bawah -70 dBFS) dibuang.
3. Tab **Zoom** terbuka otomatis dan pita langsung dipasang. Grafik Zoom:
   - ungu = pola (garis tipis = mentah), kuning putus-putus = tiruan dari pita, merah = selisih tiruan vs pola, hijau = bentuk setelah digeser.
   - **Seret titik** pita: geser Hz dan tinggi dB. **Geser di area kosong**: menggulir jendela. **Cubit**: zoom frekuensi (cubit mendatar) dan dB (cubit tegak).
   - Pita hasil tangkapan menjadi EQ nyata hanya sebesar **selisih dari bentuk awalnya**: tanpa digeser, audio persis asli; digeser, langsung terdengar.
   - **EQ: Edit / Asli** membandingkan hasil geseran dengan aslinya saat memutar.
4. **Toleransi**: pita ditambah satu per satu di puncak selisih terbesar sampai selisih maksimum sekecil toleransi (default 2 dB) atau 24 pita. **Kehalusan** pola: 1/12 sampai 1 oktaf. Setelah mengubahnya, tekan **Pasang pita**.
5. **Simpan Peta / Muat Peta**: berkas `*.peta.json` di folder `Android/data/com.example.sidiksuara/files/Peta`.

## Batas v0.1 (jujur)
- Belum diuji di HP. Yang sudah diuji: mesin hitung (capture, pita otomatis, rantai EQ, pembaca WAV) lewat tes di JVM.
- Belum ada: penanda wilayah kunci dari kumpulan Peta, mikrofon langsung, impor/ekspor ke Peta DbxComp.
- WAV lebih dari 8 menit dipotong. WAV 24/32-bit dan float dibaca lalu dijadikan 16-bit.
- Laju sampel file dipakai untuk kurva dan EQ.
