package pl.sroki.cci.android.data

import android.database.sqlite.SQLiteConstraintException
import android.util.Log
import io.sentry.Sentry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import pl.sroki.cci.android.data.datasource.local.dao.BinderPageDao
import pl.sroki.cci.android.data.datasource.local.dao.CapPositionDao
import pl.sroki.cci.android.data.datasource.local.entity.CapPosition
import pl.sroki.cci.android.data.model.CapBinderInfo
import pl.sroki.cci.android.data.model.CapSnapshot
import pl.sroki.cci.android.data.datasource.remote.firestore.CapPositionFirestoreService
import pl.sroki.cci.android.data.datasource.remote.firestore.ProducerSelection
import javax.inject.Inject
import javax.inject.Singleton
import pl.sroki.cci.android.model.binder.CapSlot
import pl.sroki.cci.android.model.binder.POSITIONS_PER_PAGE

@Singleton
class CapPositionRepository @Inject constructor(
    private val dao: CapPositionDao,
    private val binderPageDao: BinderPageDao,
    private val capCacheRepository: CapCacheRepository,
    private val capPositionFirestoreService: CapPositionFirestoreService,
    private val purchasedCapsLocalStore: PurchasedCapsLocalStore,
    private val authManager: FirebaseAuthManager
) {
    // Wybór producenta zapisany lokalnie musi trafić do każdego nowo tworzonego dokumentu
    // pozycji — inaczej kapsel wybrany PRZED przypięciem do klasera nadal gubiłby wybór.
    private suspend fun producerSelectionOf(capId: Long): ProducerSelection? =
        capCacheRepository.getByIds(listOf(capId)).firstOrNull()?.let { cached ->
            cached.selectedProducerId?.let {
                ProducerSelection(it, cached.producer, cached.country)
            }
        }

    fun getByPage(binderPageId: Long): Flow<List<CapSlot>> =
        dao.getByPage(binderPageId).map { list -> list.map { it.toSlot() } }

    suspend fun getByCapId(capId: Long): CapPosition? = dao.getByCapId(capId)

    suspend fun getBinderInfoByCapId(capId: Long): CapBinderInfo? = dao.getBinderInfoByCapId(capId)

    suspend fun getAllCapIds(): List<Long> = dao.getAllCapIds()

    /** Liczba zakupionych poza klaserami — to samo, co pokazuje zakładka Zakupione. */
    fun purchasedOutsideBindersCountFlow(): Flow<Int> =
        combine(purchasedCapsLocalStore.idsFlow, getAllCapIdsFlow()) { purchased, assigned ->
            (purchased - assigned).size
        }

    fun getAllCapIdsFlow(): Flow<Set<Long>> = dao.getAllCapIdsFlow().map { it.toSet() }

    suspend fun assign(binderPageId: Long, position: Int, capId: Long, snapshot: CapSnapshot? = null): Long {
        require(position in 1..POSITIONS_PER_PAGE) { "Pozycja musi być w zakresie 1-$POSITIONS_PER_PAGE" }
        val uid = authManager.uid.value
        val pageFirestoreId = if (uid != null) binderPageDao.getById(binderPageId)?.firestoreId else null
        // Id dokumentu bez sieci i bez zapisu; wysyłka po udanym insercie. Wcześniej dokument
        // pozycji leciał do chmury PRZED Roomem, więc kolizja UNIQUE ("Pozycja jest już zajęta")
        // zostawiała pozycję, która istnieje w Firestore i nie istnieje lokalnie — a ta wracała
        // przy najbliższym odtwarzaniu i potrafiła wyprzeć z kolekcji inny kapsel.
        val firestoreId = if (uid != null && pageFirestoreId != null) {
            capPositionFirestoreService.newDocumentId(uid)
        } else null

        val rowId = try {
            dao.insert(CapPosition(binderPageId = binderPageId, position = position, capId = capId, firestoreId = firestoreId))
        } catch (e: SQLiteConstraintException) {
            throw IllegalStateException("Pozycja $position jest już zajęta na tej stronie")
        }
        if (uid != null && pageFirestoreId != null && firestoreId != null) {
            capPositionFirestoreService.scheduleCreate(
                uid, firestoreId, pageFirestoreId, position, capId, snapshot, producerSelectionOf(capId)
            )
        }
        // Kapsel w klaserze nie jest już "zakupiony, ale nieprzypięty". Bez tego zostawał
        // na liście na zawsze — zakładka i tak go odfiltrowywała, ale zbiór puchł
        // o wpisy, które nigdy niczego nie pokażą, i szedł w tej postaci do Firestore.
        purchasedCapsLocalStore.remove(capId)
        return rowId
    }

    suspend fun reassign(capId: Long, newBinderPageId: Long, newPosition: Int, snapshot: CapSnapshot? = null) {
        require(newPosition in 1..POSITIONS_PER_PAGE) { "Pozycja musi być w zakresie 1-$POSITIONS_PER_PAGE" }
        val uid = authManager.uid.value
        val oldPos = dao.getByCapId(capId)
        val newPageFirestoreId = if (uid != null) binderPageDao.getById(newBinderPageId)?.firestoreId else null
        val newFirestoreId = if (uid != null && newPageFirestoreId != null) {
            capPositionFirestoreService.newDocumentId(uid)
        } else null

        try {
            dao.reassignFull(capId, CapPosition(binderPageId = newBinderPageId, position = newPosition, capId = capId, firestoreId = newFirestoreId))
        } catch (e: SQLiteConstraintException) {
            throw IllegalStateException("Pozycja $newPosition jest już zajęta na tej stronie")
        }
        // Chmura dopiero po udanym przeniesieniu w Roomie. Wcześniej kasowanie starego dokumentu
        // i tworzenie nowego szło PRZED zapisem lokalnym, więc nieudane przeniesienie zostawiało
        // chmurę przestawioną, a Rooma na starej pozycji — rozjazd wychodził dopiero przy restore.
        if (uid != null) {
            oldPos?.firestoreId?.let { capPositionFirestoreService.scheduleDelete(uid, it) }
            if (newPageFirestoreId != null && newFirestoreId != null) {
                capPositionFirestoreService.scheduleCreate(
                    uid, newFirestoreId, newPageFirestoreId, newPosition, capId, snapshot, producerSelectionOf(capId)
                )
            } else {
                // Strona docelowa powstała offline (brak firestoreId): lokalne przeniesienie się
                // udaje, a chmura dalej wiąże kapsel ze starą pozycją — po odtworzeniu wróciłby
                // w złe miejsce. Analogiczny przypadek w moveToBinder nie może przejść cicho.
                val opis = "przeniesienie kapsla $capId poza synchronizacją " +
                    "(newPageFirestoreId=$newPageFirestoreId, newFirestoreId=$newFirestoreId)"
                Log.w("CCI_SYNC", opis)
                Sentry.captureMessage(opis)
            }
        }
        purchasedCapsLocalStore.remove(capId)
    }

    /**
     * Podmienia kapsel w tym samym miejscu klasera (klaser, strona, pozycja): [oldCapId] schodzi
     * z pozycji, a [newCapId] zajmuje ją w jednej transakcji, więc awaria w połowie nie zostawi
     * pustego slotu. Używane, gdy pod numerem [oldCapId] katalog ma teraz inny kapsel, a właściwy
     * użytkownik znalazł pod innym numerem.
     *
     * Stary kapsel zostaje w kolekcji konta i wraca na listę „Zakupione, ale nieprzypięte" — tak
     * jak przy zwykłym odpięciu; usunięcie go z kolekcji to osobna decyzja użytkownika. Nowy
     * schodzi z tej listy, bo trafia do klasera (jak w [assign]).
     */
    suspend fun replaceCap(oldCapId: Long, newCapId: Long, snapshot: CapSnapshot? = null) {
        val old = dao.getByCapId(oldCapId)
            ?: throw IllegalStateException("Kapsel $oldCapId nie jest przypięty do klasera")
        if (dao.getByCapId(newCapId) != null) {
            throw IllegalStateException("Kapsel $newCapId jest już przypięty do klasera")
        }
        val uid = authManager.uid.value
        val pageFirestoreId = if (uid != null) binderPageDao.getById(old.binderPageId)?.firestoreId else null
        val newFirestoreId = if (uid != null && pageFirestoreId != null) {
            capPositionFirestoreService.newDocumentId(uid)
        } else null

        dao.reassignFull(
            oldCapId,
            CapPosition(
                binderPageId = old.binderPageId, position = old.position,
                capId = newCapId, firestoreId = newFirestoreId
            )
        )
        // Chmura dopiero po udanej transakcji lokalnej — jak w assign/reassign.
        if (uid != null) {
            old.firestoreId?.let { capPositionFirestoreService.scheduleDelete(uid, it) }
            if (pageFirestoreId != null && newFirestoreId != null) {
                capPositionFirestoreService.scheduleCreate(
                    uid, newFirestoreId, pageFirestoreId, old.position, newCapId, snapshot,
                    producerSelectionOf(newCapId)
                )
            } else {
                val opis = "podmiana kapsla $oldCapId→$newCapId poza synchronizacją " +
                    "(pageFirestoreId=$pageFirestoreId, newFirestoreId=$newFirestoreId)"
                Log.w("CCI_SYNC", opis)
                Sentry.captureMessage(opis)
            }
        }
        purchasedCapsLocalStore.add(oldCapId)
        purchasedCapsLocalStore.remove(newCapId)
    }

    /** Odśwież snapshot pozycji w Firestore (po „zaakceptuj nowy" w rozjeździe). */
    suspend fun updateSnapshot(capId: Long, snapshot: CapSnapshot) {
        val uid = authManager.uid.value ?: return
        val fsId = dao.getByCapId(capId)?.firestoreId ?: return
        // Room chroni country przy ręcznie wybranym producencie (CASE WHEN selected_producer_id
        // IS NULL w upsertSnapshot, wołanym tuż przed tym) — Firestore nie ma warunkowego
        // zapisu, więc bierzemy już ochronioną wartość z Rooma zamiast surowego kraju z katalogu,
        // który nadpisałby wybór producenta w chmurze.
        val protectedCountry = capCacheRepository.getCountry(capId) ?: snapshot.country
        capPositionFirestoreService.scheduleUpdateSnapshot(uid, fsId, snapshot.copy(country = protectedCountry))
    }

    /**
     * Utrwal ręczny wybór producenta w Firestore, żeby przetrwał reinstalację aplikacji.
     * Kapsel bez pozycji w klaserze nie ma dokumentu do aktualizacji — wybór dojedzie
     * do chmury przy przypięciu, przez producerSelectionOf() w assign()/reassign().
     */
    suspend fun updateProducerSelection(capId: Long, selection: ProducerSelection) {
        val uid = authManager.uid.value ?: return
        val fsId = dao.getByCapId(capId)?.firestoreId ?: return
        capPositionFirestoreService.scheduleUpdateProducer(uid, fsId, selection)
    }

    /** Odwrotność [updateProducerSelection] — porzucenie ręcznego wyboru musi też zniknąć z Firestore. */
    suspend fun clearProducerSelection(capId: Long) {
        val uid = authManager.uid.value ?: return
        val fsId = dao.getByCapId(capId)?.firestoreId ?: return
        capPositionFirestoreService.scheduleClearProducer(uid, fsId)
    }

    suspend fun getTotalCount(): Int = dao.countAll()

    suspend fun unassign(capId: Long) {
        val uid = authManager.uid.value
        val firestoreId = if (uid != null) dao.getByCapId(capId)?.firestoreId else null
        // Chmura dopiero po udanym usunięciu lokalnym — tak jak w assign/reassign i sąsiednich
        // repozytoriach. Odwrotna kolejność zostawiała ducha: padnięcie procesu między krokami
        // kasowało dokument w Firestore, a wiersz w Room zostawał — przy kolejnym wymuszonym
        // odtworzeniu ta pozycja by nie wróciła.
        dao.deleteByCapId(capId)
        if (uid != null && firestoreId != null) {
            capPositionFirestoreService.scheduleDelete(uid, firestoreId)
        }
    }

    /**
     * Odpięcie kapsla, który zostaje w kolekcji — wraca na listę „zakupione, ale nieprzypięte".
     *
     * `assign`/`reassign` zdejmują kapsel z tej listy, a samo `unassign` go tam nie odkłada.
     * Odpięcie bez tego kroku gubiło kapsel: nie miał już pozycji w klaserze i nie było go
     * w magazynie zakupionych, więc znikał z aplikacji, mimo że po stronie API dalej był
     * w kolekcji. Dotyczy odpięcia z rozjazdu — przy przejściu na „Brak" kapsel wychodzi
     * z kolekcji i wtedy używa się zwykłego `unassign`.
     */
    suspend fun unassignToPurchased(capId: Long) {
        unassign(capId)
        purchasedCapsLocalStore.add(capId)
    }
}
