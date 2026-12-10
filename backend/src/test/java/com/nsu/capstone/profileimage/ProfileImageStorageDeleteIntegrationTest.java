package com.nsu.capstone.profileimage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.identity.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.core.exception.SdkClientException;

/** 저장소를 켠 지우기(ADR profile_image/00 E1). */
class ProfileImageStorageDeleteIntegrationTest extends ProfileImageStorageIntegrationTestBase {

    @MockitoSpyBean
    private ProfileImageStore objectStore;

    @Test
    void 지우면_응답_전에_객체도_지우고_유예_시간_뒤_다시_확인하게_남긴다() throws Exception {
        String key = insertImage(artist);
        store(key);

        remove(artist).andExpect(status().isNoContent());

        assertThat(imageKeys(artist)).isEmpty();
        assertThat(storedKeys()).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT deleted_at IS NOT NULL AND due_at - deleted_at = INTERVAL '15 minutes'"
                                + " FROM profile_image_deletions WHERE object_key = ?",
                        Boolean.class,
                        key))
                .isTrue();
    }

    @Test
    void 객체를_지우지_못해도_204이고_키가_대기열에_남는다() throws Exception {
        String key = insertImage(artist);
        doThrow(SdkClientException.create("저장소에 닿지 않는다")).when(objectStore).deleteAll(any());

        remove(artist).andExpect(status().isNoContent());

        assertThat(imageKeys(artist)).isEmpty();
        assertThat(jdbcTemplate.queryForList(
                        "SELECT object_key FROM profile_image_deletions WHERE deleted_at IS NULL", String.class))
                .containsExactly(key);
    }

    private ResultActions remove(User caller) throws Exception {
        return mockMvc.perform(delete("/api/v1/me/profile-image").header("Authorization", bearer(caller)));
    }
}
