package com.shiporbit.backend.rate.service;

import com.shiporbit.backend.entity.StateEntity;
import com.shiporbit.backend.exception.PincodeNotFoundException;
import com.shiporbit.backend.rate.cache.PartnerDirectory;
import com.shiporbit.backend.rate.dto.response.PincodeLookupResponse;
import com.shiporbit.backend.rate.entity.PartnerPincodeEntity;
import com.shiporbit.backend.rate.entity.PartnerPincodeId;
import com.shiporbit.backend.rate.entity.PincodeMasterEntity;
import com.shiporbit.backend.rate.provider.LivePartnerQuoteProvider;
import com.shiporbit.backend.rate.repository.PartnerPincodeRepository;
import com.shiporbit.backend.rate.repository.PincodeMasterRepository;
import com.shiporbit.backend.rate.routing.PartnerAllowlistProperties;
import com.shiporbit.backend.rate.routing.PartnerProfileProperties;
import com.shiporbit.backend.repository.StateRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PincodeLookupServiceTest {

    private static PartnerPincodeEntity row(int partnerId, String city, int stateId) {
        PartnerPincodeEntity e = new PartnerPincodeEntity();
        e.setId(new PartnerPincodeId(partnerId, "400601"));
        e.setCityCode(city);
        e.setStateId(stateId);
        return e;
    }

    @Test
    void locationIsTheOneMostPartnersAgreeOn() {
        // Real data shape (400601): Amazon, Ekart, XpressBees say THANE, Pikndel says MUMBAI.
        List<PartnerPincodeEntity> rows = List.of(row(4, "THANE", 14), row(10, "THANE", 14), row(11, "MUMBAI", 14), row(14, "THANE", 14));
        assertEquals("THANE", PincodeLookupService.mostCommonLocation(rows).getCityCode());
    }

    @Test
    void tieGoesToLowestPartnerId() {
        List<PartnerPincodeEntity> rows = List.of(row(4, "LEH_LADAKH", 34), row(9, "LEH", 34));
        assertEquals("LEH_LADAKH", PincodeLookupService.mostCommonLocation(rows).getCityCode());
    }

    @Test
    void cityCodeBecomesADisplayName() {
        assertEquals("Delhi NCR", PincodeLookupService.districtName("DELHI_NCR"));
        assertEquals("24 Paraganas North", PincodeLookupService.districtName("24_PARAGANAS_NORTH"));
        assertEquals("Pune", PincodeLookupService.districtName("PUNE"));
        assertNull(PincodeLookupService.districtName(" "));
    }

    // ---- lookup(): partner rows first, pincode master as fallback (2026-11-24) ----

    private final PartnerPincodeRepository pincodeRepo = mock(PartnerPincodeRepository.class);
    private final PincodeMasterRepository masterRepo = mock(PincodeMasterRepository.class);
    private final StateRepository stateRepo = mock(StateRepository.class);
    private final PartnerDirectory directory = mock(PartnerDirectory.class);
    private final LivePartnerQuoteProvider liveProvider = mock(LivePartnerQuoteProvider.class);

    private PincodeLookupService service() {
        when(directory.names()).thenReturn(Map.of(4, "AMAZON_SHIPPING", 10, "EKART"));
        when(liveProvider.livePartnerIds()).thenReturn(Set.of(10));
        StateEntity rajasthan = new StateEntity();
        rajasthan.setId(21);
        rajasthan.setName("Rajasthan");
        rajasthan.setCode("RJ");
        StateEntity manipur = new StateEntity();
        manipur.setId(15);
        manipur.setName("Manipur");
        manipur.setCode("MN");
        when(stateRepo.findById(21)).thenReturn(Optional.of(rajasthan));
        when(stateRepo.findById(15)).thenReturn(Optional.of(manipur));
        return new PincodeLookupService(pincodeRepo, stateRepo, directory,
                new PartnerAllowlistProperties(List.of("AMAZON_SHIPPING", "EKART"), List.of()),
                new PartnerProfileProperties(Map.of()), liveProvider, masterRepo);
    }

    private static PartnerPincodeEntity coverage(int partnerId, String pin, String city, int stateId) {
        PartnerPincodeEntity e = new PartnerPincodeEntity();
        e.setId(new PartnerPincodeId(partnerId, pin));
        e.setCityCode(city);
        e.setStateId(stateId);
        e.setDelivery(true);
        return e;
    }

    @Test
    void liveApiPartnersRowIsUsed() {
        // 795107: only Ekart (live API) lists it after V20 - was a 404 before.
        PincodeLookupService service = service();
        when(pincodeRepo.findByIdPincode("795107")).thenReturn(List.of(coverage(10, "795107", "KANGPOKPI", 15)));
        PincodeLookupResponse r = service.lookup("795107");
        assertEquals("Kangpokpi", r.district());
        assertEquals("Manipur", r.state());
        assertTrue(r.serviceable());
        assertEquals(1, r.partners().size());
    }

    @Test
    void noPartnerRowFallsBackToPincodeMaster() {
        // 341020: no partner lists it after V20; the master knows it is Nagaur, Rajasthan.
        PincodeLookupService service = service();
        when(pincodeRepo.findByIdPincode("341020")).thenReturn(List.of());
        PincodeMasterEntity m = new PincodeMasterEntity();
        m.setPincode("341020");
        m.setCityCode("NAGAUR");
        m.setStateId(21);
        m.setSource("CHECKLIST_AMAZON_V13");
        when(masterRepo.findById("341020")).thenReturn(Optional.of(m));
        PincodeLookupResponse r = service.lookup("341020");
        assertEquals("Nagaur", r.district());
        assertEquals("RJ", r.stateCode());
        assertFalse(r.serviceable());
        assertTrue(r.partners().isEmpty());
        assertEquals(List.of("Ekart"), r.checkedPerRoute());
    }

    @Test
    void unknownEverywhereIsNotFound() {
        PincodeLookupService service = service();
        when(pincodeRepo.findByIdPincode("290621")).thenReturn(List.of());
        when(masterRepo.findById("290621")).thenReturn(Optional.empty());
        assertThrows(PincodeNotFoundException.class, () -> service.lookup("290621"));
    }
}
