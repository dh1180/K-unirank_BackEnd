package com.kunirank.api.university;
import com.kunirank.api.university.service.UniversityCampusService;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class UniversityCampusServiceTest {
    @Test void schoolFamiliesDoNotGroupUnrelatedNames() {
        assertEquals("중앙대학교",UniversityCampusService.family("중앙대학교 다빈치캠퍼스"));
        assertNotEquals(UniversityCampusService.family("중앙대학교"),UniversityCampusService.family("중앙승가대학교"));
        assertNotEquals(UniversityCampusService.family("서울대학교"),UniversityCampusService.family("서울여자대학교"));
        assertEquals("단국대학교",UniversityCampusService.family("단국대학교(천안캠퍼스)"));
    }
    @Test void addressIdentityRetainsDifferentLocationsButIgnoresOfficeNotesAndOldDistricts() {
        assertEquals(UniversityCampusService.addressKey("경기도 부천시 원미구 지봉로 43 (역곡동)"),UniversityCampusService.addressKey("경기도 부천시 지봉로 43 가톨릭대학교"));
        assertEquals(UniversityCampusService.addressKey("서울 동작구 흑석로 84"),UniversityCampusService.addressKey("서울특별시 동작구 흑석로 84 (흑석동, 중앙대학교), 입학처 2층"));
        assertNotEquals(UniversityCampusService.addressKey("경기도 안성시 서동대로 4726"),UniversityCampusService.addressKey("서울특별시 동작구 흑석로 84"));
    }
}
