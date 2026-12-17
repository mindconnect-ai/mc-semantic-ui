package ai.mindconnect.ui.stateful.store;

class InMemoryViewStateStoreTest extends ViewStateStoreContract {

    @Override
    protected ViewStateStore newStore() {
        return new InMemoryViewStateStore();
    }
}
