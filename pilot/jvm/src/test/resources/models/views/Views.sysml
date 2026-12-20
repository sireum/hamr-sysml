// A view that satisfies viewpoints (SatisfyRequirementUsageAdapter.addSatisfiedViewpointSubsetting), one with its
// subject bound (no subsetting) and one in a view definition. The pilot's validator rejects each of them ("A requirement
// must be typed by one requirement definition"), so no accepted model reaches this; the resolution is compared.
package Views {
	part def Vehicle;
	part vehicle : Vehicle;

	viewpoint def SafetyViewpoint;
	viewpoint safety : SafetyViewpoint;
	viewpoint cost;

	view def SafetyView {
		satisfy safety;
	}

	view safetyView : SafetyView {
		satisfy cost;
		satisfy requirement safety2 : SafetyViewpoint by vehicle;
		expose vehicle;
	}
}
