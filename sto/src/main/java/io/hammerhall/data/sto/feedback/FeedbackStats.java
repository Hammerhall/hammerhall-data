package io.hammerhall.data.sto.feedback;

import java.util.Locale;

/** Счёт отзывов и вопросов при записи — для журнала сборки и коридоров. */
final class FeedbackStats {
    long submissions, fiveStars, auto, human;
    final long[] byStatus = new long[4], byReason = new long[7];
    long answers, votes, reviewsNoVotes, questions, questionAnswers, buyerAnswers, wrongAnswers, bomb, farm;

    void count(byte status, int reason, int score, int by) {
        submissions++;
        byStatus[status]++;
        if (reason >= 0) byReason[reason]++;
        if (score == 5) fiveStars++;
        if (by == 0) auto++;
        else if (by == 1) human++;
    }

    double fiveShare() {
        return submissions == 0 ? 0 : (double) fiveStars / submissions;
    }

    double autoShare() {
        return auto + human == 0 ? 0 : (double) auto / (auto + human);
    }

    @Override
    public String toString() {
        StringBuilder r = new StringBuilder();
        for (int i = 0; i < byReason.length; i++) {
            r.append(i == 0 ? "" : ", ").append(FeedbackSim.REASONS[i]).append(' ').append(byReason[i]);
        }
        return String.format(Locale.ROOT, "подач %d (опубликовано %d, отклонено %d: %s; в очереди %d, отозвано %d), 5★ %.1f %%, "
                        + "правилами %.1f %%; заложено: волна о цене %d, накрутка %d; ответов на отзывы %d; голосов %d, отзывов "
                        + "без голосов %d; вопросов %d, ответов %d (покупателей %d, неверных %d)",
                submissions, byStatus[0], byStatus[1], r, byStatus[2], byStatus[3], 100 * fiveShare(), 100 * autoShare(), bomb,
                farm, answers, votes, reviewsNoVotes, questions, questionAnswers, buyerAnswers, wrongAnswers);
    }
}
