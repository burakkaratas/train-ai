# Mimari Dokümantasyon

Bu klasör projenin mimari bilgisini kod ile aynı depoda tutar (*docs-as-code*).
Doküman kodla birlikte versiyonlanır ve kod değişikliği ile aynı commit'te güncellenir.

```
arch/
├── README.md        # bu dosya
├── roadmap.md       # adımların yol haritası
├── services.md      # servis haritası: bounded context'ler, context map, portlar
├── testing.md       # test stratejisi: test türleri, kurallar, araçlar
├── adr/             # Mimari Karar Kayıtları (Architecture Decision Records)
│   ├── README.md    # nasıl ADR eklenir; indeks ADR-0000'da
│   ├── template.md  # MADR şablonu (Türkçe)
│   └── NNNN-*.md    # kararlar (0000: proje ilkeleri ve indeks)
├── ai/              # Çalışma yöntemleri, Konsey
└── steps/           # her adımın öğretici anlatımı
```

## Kurallar

- Her önemli teknik karar bir ADR ile kayda geçer ([ADR-0001](adr/0001-mimari-kararlari-madr-ile-kaydet.md)).
- ADR, kararı uygulayan kodla **aynı adımda** (aynı commit/tag) yazılır.
- Her ADR, değerlendirilen alternatifleri artı/eksileriyle ve **kaynak bağlantılarıyla** listeler.
- Kabul edilmiş bir ADR'nin içeriği değiştirilmez. Karar değişirse yeni bir ADR yazılır, eskisi `superseded` olarak işaretlenir.
