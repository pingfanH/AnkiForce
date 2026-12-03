package ankiforce.pingfanh.top;

/** The current card can be graded. Its previous neighbour can only be viewed. */
final class ReviewNavigation {
    private final long started;
    private boolean previous, currentAnswer, previousAnswer;
    private long enteredHistory, historyMillis;

    ReviewNavigation(long now) { started = now; }

    boolean previous() { return previous; }
    boolean answer() { return previous ? previousAnswer : currentAnswer; }
    boolean canGrade() { return !previous && currentAnswer; }

    void reveal() {
        if (previous) previousAnswer = !previousAnswer;
        else currentAnswer = true;
    }

    void toggleHistory(long now) {
        if (previous) historyMillis += now - enteredHistory;
        else {
            enteredHistory = now;
            previousAnswer = false;
        }
        previous = !previous;
    }

    long answerMillis(long now) {
        return (previous ? enteredHistory : now) - started - historyMillis;
    }
}
