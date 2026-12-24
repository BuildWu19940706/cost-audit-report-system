package com.pipeline.report.module.fetch;

import com.pipeline.report.module.fetch.application.FetchProfileUseCase;
import com.pipeline.report.module.fetch.facade.FetchProfileFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 过渡薄委托桥接（零 SQL / 零 {@code @Transactional}，兼容待 T19 切换的 {@code TaskAndVersionService} 与既有测试）。
 * 新代码请直接依赖 {@link FetchProfileFacade} 或 {@link FetchProfileUseCase}。
 */
@Deprecated
@Service
@RequiredArgsConstructor
public class FetchProfileService {

    private final FetchProfileUseCase fetchProfileUseCase;

    public record LockedRoute(
            Long profileGid,
            String profileCode,
            String profileName,
            Long tmplGid,
            String blockKey,
            String planKey,
            Map<String, Object> extraParams
    ) {
        public Map<String, Object> toMap() {
            return new FetchProfileFacade.LockedRoute(
                    profileGid, profileCode, profileName, tmplGid, blockKey, planKey, extraParams).toMap();
        }

        static LockedRoute from(FetchProfileFacade.LockedRoute r) {
            return new LockedRoute(
                    r.profileGid(), r.profileCode(), r.profileName(),
                    r.tmplGid(), r.blockKey(), r.planKey(), r.extraParams());
        }
    }

    public List<Map<String, Object>> listProfiles() {
        return fetchProfileUseCase.listProfiles();
    }

    public Map<String, Object> getProfileDetail(Long profileGid) {
        return fetchProfileUseCase.getProfileDetail(profileGid);
    }

    public List<Map<String, Object>> listTemplateBlockCandidates() {
        return fetchProfileUseCase.listTemplateBlockCandidates();
    }

    public Map<String, Object> createProfile(Map<String, Object> req) {
        return fetchProfileUseCase.createProfile(req);
    }

    public Map<String, Object> updateProfile(Long profileGid, Map<String, Object> req) {
        return fetchProfileUseCase.updateProfile(profileGid, req);
    }

    public Map<String, Object> deleteProfile(Long profileGid) {
        return fetchProfileUseCase.deleteProfile(profileGid);
    }

    public void assertProfileCompatibleWithDataVersion(Long profileGid, Long dataVersionGid) {
        fetchProfileUseCase.assertProfileCompatibleWithDataVersion(profileGid, dataVersionGid);
    }

    public Optional<LockedRoute> resolveLockedRoute(Long dataVersionGid, Long tmplGid, String blockKey) {
        return fetchProfileUseCase.resolveLockedRoute(dataVersionGid, tmplGid, blockKey).map(LockedRoute::from);
    }

    public Map<String, Map<String, Object>> listLockedRoutesForTemplate(Long dataVersionGid, Long tmplGid) {
        return fetchProfileUseCase.listLockedRoutesForTemplate(dataVersionGid, tmplGid);
    }
}
