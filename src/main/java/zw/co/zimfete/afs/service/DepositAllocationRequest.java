package zw.co.zimfete.afs.service;

import zw.co.zimfete.afs.domain.AssetType;

public class DepositAllocationRequest {
    private boolean surveyNotDone;
    public boolean isSurveyNotDone() { return surveyNotDone; }
    public void setSurveyNotDone(boolean value) { surveyNotDone = value; }
    private Long projectId;
    private boolean createProject;
    private AssetType assetType;
    private String assetDescription;
    private String reason;
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public boolean isCreateProject() { return createProject; }
    public void setCreateProject(boolean createProject) { this.createProject = createProject; }
    public AssetType getAssetType() { return assetType; }
    public void setAssetType(AssetType assetType) { this.assetType = assetType; }
    public String getAssetDescription() { return assetDescription; }
    public void setAssetDescription(String assetDescription) { this.assetDescription = assetDescription; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
