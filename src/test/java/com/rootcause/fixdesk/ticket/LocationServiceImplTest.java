package com.rootcause.fixdesk.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.rootcause.fixdesk.common.AuditService;
import com.rootcause.fixdesk.common.ForbiddenException;
import com.rootcause.fixdesk.common.NotFoundException;
import com.rootcause.fixdesk.common.Role;
import com.rootcause.fixdesk.security.SessionUser;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

class LocationServiceImplTest {

    private static final String IP = "10.0.0.1";
    private static final String NOTE = "only access to floors 2 to 5";

    private static final SessionUser ADMIN = new SessionUser(1, "Admin", Role.ADMIN);
    private static final SessionUser TECH = new SessionUser(20, "Farid", Role.TECHNICIAN);
    private static final SessionUser USER = new SessionUser(10, "Aina", Role.USER);

    private final LocationDao locationDao = mock(LocationDao.class);
    private final AuditService audit = mock(AuditService.class);
    private final LocationServiceImpl service = new LocationServiceImpl(locationDao, audit);

    private static LocationForm form(String name, String building, boolean critical, String note, boolean hidden) {
        LocationForm form = new LocationForm();
        form.setName(name);
        form.setBuilding(building);
        form.setCritical(critical);
        form.setCriticalNote(note);
        form.setHidden(hidden);
        return form;
    }

    private void liftIsStored() {
        when(locationDao.findById(7))
                .thenReturn(Optional.of(new Location(7, "Block A lift", "Block A", true, NOTE, false)));
    }

    private void nothingWasWritten() {
        verify(locationDao, never()).insert(any(), any(), anyBoolean(), any(), anyBoolean());
        verify(locationDao, never()).update(anyLong(), any(), any(), anyBoolean(), any(), anyBoolean());
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    // ---- reading ----

    @Test
    void listAllIncludesHiddenLocations() {
        List<Location> all = List.of(new Location(1, "Computer Lab 1", "Block A", false, null, false),
                new Location(9, "Old Server Room", "Block B", false, null, true));
        when(locationDao.findAll()).thenReturn(all);

        assertThat(service.listAll()).isEqualTo(all);
        verify(locationDao, never()).findVisible();
    }

    @Test
    void formForCarriesTheStoredValues() {
        liftIsStored();

        LocationForm form = service.formFor(7);

        assertThat(form.getName()).isEqualTo("Block A lift");
        assertThat(form.getBuilding()).isEqualTo("Block A");
        assertThat(form.isCritical()).isTrue();
        assertThat(form.getCriticalNote()).isEqualTo(NOTE);
        assertThat(form.isHidden()).isFalse();
    }

    @Test
    void aMissingLocationIsNotFound() {
        when(locationDao.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.formFor(99)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(ADMIN, 99, form("Lab", "Block A", false, null, false), IP))
                .isInstanceOf(NotFoundException.class);
        nothingWasWritten();
    }

    // ---- create ----

    @Test
    void createStoresACriticalLocationWithItsNoteTrimmedAndIsAudited() {
        when(locationDao.insert("Block C lift", "Block C", true, NOTE, false)).thenReturn(12L);

        long id = service.create(ADMIN, form("  Block C lift ", " Block C", true, "  " + NOTE + " ", false), IP);

        assertThat(id).isEqualTo(12L);
        verify(locationDao).insert("Block C lift", "Block C", true, NOTE, false);
        verify(audit).log(1L, "LOCATION_CREATED", "LOCATION", 12L, "critical=true hidden=false", IP);
    }

    @Test
    void aLocationThatIsNotCriticalIsStoredWithoutANote() {
        when(locationDao.insert("Computer Lab 3", "Block B", false, null, true)).thenReturn(13L);

        service.create(ADMIN, form("Computer Lab 3", "Block B", false, "a note left in the field", true), IP);

        verify(locationDao).insert("Computer Lab 3", "Block B", false, null, true);
        verify(audit).log(1L, "LOCATION_CREATED", "LOCATION", 13L, "critical=false hidden=true", IP);
    }

    @Test
    void aSecondLocationWithTheSameBuildingAndNameIsRefused() {
        when(locationDao.insert(any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenThrow(new DuplicateKeyException("uk building name"));

        assertThatThrownBy(() -> service.create(ADMIN, form("Computer Lab 1", "Block A", false, null, false), IP))
                .isInstanceOf(DuplicateLocationException.class);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void aCriticalLocationWithoutANoteIsRefusedEvenWhenTheControllerMissedIt() {
        assertThatThrownBy(() -> service.create(ADMIN, form("Block C lift", "Block C", true, "   ", false), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, form("Block C lift", "Block C", true, null, false), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWritten();
    }

    @Test
    void missingOrTooLongTextIsRefused() {
        assertThatThrownBy(() -> service.create(ADMIN, form(" ", "Block C", false, null, false), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, form("Lab", null, false, null, false), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, form("x".repeat(101), "Block C", false, null, false), IP))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(ADMIN, form("Lab", "Block C", true, "x".repeat(256), false), IP))
                .isInstanceOf(IllegalArgumentException.class);
        nothingWasWritten();
    }

    // ---- update ----

    @Test
    void updateChangesEveryFieldAndIsAudited() {
        liftIsStored();

        service.update(ADMIN, 7, form(" Block A main lift ", "Block A", true, NOTE, true), IP);

        verify(locationDao).update(7L, "Block A main lift", "Block A", true, NOTE, true);
        verify(audit).log(1L, "LOCATION_UPDATED", "LOCATION", 7L, "critical=true hidden=true", IP);
    }

    @Test
    void takingTheCriticalFlagAwayAlsoRemovesTheNote() {
        liftIsStored();

        service.update(ADMIN, 7, form("Block A lift", "Block A", false, NOTE, false), IP);

        verify(locationDao).update(7L, "Block A lift", "Block A", false, null, false);
        verify(audit).log(1L, "LOCATION_UPDATED", "LOCATION", 7L, "critical=false hidden=false", IP);
    }

    @Test
    void renamingToAnExistingBuildingAndNameIsRefused() {
        liftIsStored();
        when(locationDao.update(anyLong(), any(), any(), anyBoolean(), any(), anyBoolean()))
                .thenThrow(new DuplicateKeyException("uk building name"));

        assertThatThrownBy(() -> service.update(ADMIN, 7, form("Computer Lab 1", "Block A", false, null, false), IP))
                .isInstanceOf(DuplicateLocationException.class);
        verify(audit, never()).log(any(), anyString(), any(), any(), any(), any());
    }

    // ---- who may call, and what is logged ----

    @Test
    void onlyAnAdminCanChangeLocationsEvenBehindTheRoleGuard() {
        for (SessionUser other : List.of(TECH, USER)) {
            assertThatThrownBy(() -> service.create(other, form("Lab", "Block C", false, null, false), IP))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> service.update(other, 7, form("Lab", "Block C", false, null, false), IP))
                    .isInstanceOf(ForbiddenException.class);
        }
        nothingWasWritten();
    }

    @Test
    void theAuditDetailCarriesTheTwoFlagsAndNoText() {
        when(locationDao.insert(any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(12L);

        service.create(ADMIN, form("Block C lift", "Block C", true, NOTE, false), IP);

        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(audit).log(any(), anyString(), any(), any(), detail.capture(), any());
        assertThat(detail.getValue()).isEqualTo("critical=true hidden=false")
                .doesNotContain("Block C").doesNotContain(NOTE);
    }
}
