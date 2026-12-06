# Shared read-only physical dispatch

Independent builds delegate read-only observer registration and ordered logical leases to SharedHookDispatch. Physical installer returns a real libxposed release handle, refuses duplicate physical ownership and preserves the existing FeatureFaultGuard capture/publish boundaries. Native proceed occurs once through NativeObserverPipeline; mutating hooks retain their framework order. This does not yet wire HookRepairEngine to native failures or replace the host's fault guard. Legacy sources unchanged.
