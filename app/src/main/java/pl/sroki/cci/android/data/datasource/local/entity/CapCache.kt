package pl.sroki.cci.android.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cap_cache")
data class CapCache(
    @PrimaryKey @ColumnInfo(name = "cap_id") val capId: Long,
    @ColumnInfo(name = "country") val country: String = "",
    @ColumnInfo(name = "image_url") val imageUrl: String = "",
    // Snapshot identyfikujący kapsel (odporność na zmiany w katalogu crowncaps).
    @ColumnInfo(name = "name") val name: String = "",
    // Fingerprint do wykrywania rozjazdów (createdAt/createdById niezmienne; updatedAt = tania zmiana).
    @ColumnInfo(name = "created_at") val createdAt: String? = null,
    @ColumnInfo(name = "created_by_id") val createdById: Int? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: String? = null,
    // Stan weryfikacji.
    @ColumnInfo(name = "last_verified_at") val lastVerifiedAt: Long? = null,
    @ColumnInfo(name = "catalog_status") val catalogStatus: String = "unknown",
    // Ręczny wybór producenta dla kapsli "-Multiple countries" — nadpisuje country/producer
    // ponad surowy wpis z API. selectedProducerId identyfikuje wpis w cap.producers do
    // porównania przy weryfikacji (patrz CollectionVerifier).
    @ColumnInfo(name = "selected_producer_id") val selectedProducerId: Int? = null,
    @ColumnInfo(name = "producer") val producer: String = "",
    // Katalog nie ma zdjęcia dla tego kapsla (albo nie zna go wcale). Bez tego znacznika
    // pusty image_url jest nieodróżnialny od "jeszcze nie pobraliśmy" i Klasery odpytywały
    // API o ten sam kapsel przy każdym wejściu na ekran.
    @ColumnInfo(name = "image_unavailable") val imageUnavailable: Boolean = false,
    // Świeże wartości z katalogu zapamiętane przy wykryciu rozjazdu (UPDATED/SWAPPED), żeby
    // ekran weryfikacji pokazał „było → jest" bez zapytania do sieci, a „Zaakceptuj nowy"
    // zapisało dokładnie to, co użytkownik widział. NULL = brak rozjazdu albo rozjazd sprzed
    // tych kolumn (wtedy wartości dociąga ponowna weryfikacja lub otwarcie kapsla).
    // Każda decyzja (zachowaj/zaakceptuj/odepnij) i każdy zgodny skan czyszczą wszystkie.
    @ColumnInfo(name = "fresh_name") val freshName: String? = null,
    @ColumnInfo(name = "fresh_country") val freshCountry: String? = null,
    @ColumnInfo(name = "fresh_image_url") val freshImageUrl: String? = null,
    @ColumnInfo(name = "fresh_created_at") val freshCreatedAt: String? = null,
    @ColumnInfo(name = "fresh_created_by_id") val freshCreatedById: Int? = null,
    @ColumnInfo(name = "fresh_updated_at") val freshUpdatedAt: String? = null,
    @ColumnInfo(name = "fresh_producer") val freshProducer: String? = null,
    // Dodatkowe pola śledzone dla wszystkich kapsli: rok, lista producentów (posortowane nazwy)
    // i info. Nullable, bo dla kapsli sprzed migracji nie mamy wartości „przed" —
    // [extrasBaselined] mówi, czy zostały już zapisane. Dopóki false, ich zmian nie zgłaszamy:
    // pierwsze sprawdzenie tylko zapisuje wartości (baseline), bez alarmu.
    @ColumnInfo(name = "year") val year: Int? = null,
    @ColumnInfo(name = "producers") val producers: String? = null,
    @ColumnInfo(name = "info") val info: String? = null,
    @ColumnInfo(name = "extras_baselined") val extrasBaselined: Boolean = false,
    // Świeże wartości tych pól przy rozjeździe; fresh_producers != NULL oznacza, że rozjazd
    // został zapisany już ze świeżymi dodatkami (fresh_year bywa NULL, gdy kapsel nie ma roku).
    @ColumnInfo(name = "fresh_year") val freshYear: Int? = null,
    @ColumnInfo(name = "fresh_producers") val freshProducers: String? = null,
    @ColumnInfo(name = "fresh_info") val freshInfo: String? = null
)
