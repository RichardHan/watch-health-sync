package dev.watchhealth.sync;

/**
 * A ready-to-paste prompt that lets another AI (ChatGPT, Gemini, Claude and others, through
 * their own Google Drive access) read the private health sheet correctly: where it is, how the
 * tabs are laid out, and how to treat blanks and dates. Pure Java so it can be tested.
 */
final class SheetPrompt {
    private SheetPrompt() {}

    static String url(String file) { return "https://docs.google.com/spreadsheets/d/" + file; }

    static String build(String file, String language, String zone) {
        StringBuilder daily = new StringBuilder();
        for (String[] column : HealthTables.DAILY_COLUMNS) {
            if (daily.length() > 0) daily.append(", ");
            daily.append(column[0]);
        }
        return "Please read my personal health data in this Google Sheet: " + url(file) + "\n"
                + "It is my own private sheet, written by my phone from my smartwatch (watch app -> Health Connect). "
                + "Only read it; never edit, sort or share it.\n\n"
                + "Layout:\n"
                + "- Daily: one row per day, keyed by date (YYYY-MM-DD). Columns: " + daily + ".\n"
                + "- Hourly: one row per clock hour that has any reading, keyed by the start of the hour.\n"
                + "- Events: one row per exercise session, sleep session and single measurement.\n"
                + "- Schema: every column with its unit, description, source, provided_now and first/last date. "
                + "Read it first and skip columns whose provided_now is never or not_permitted.\n\n"
                + "Rules: all times are local time in " + zone + ". A blank cell means no record that day "
                + "(watch not worn, charging or not synced); it is not zero, so never count it as zero. "
                + "missing_data lists the kinds of data missing that day. Sleep counts on the wake date. "
                + "resting_hr_est_bpm is the app's resting heart-rate estimate from heart rate during sleep. "
                + "Compare periods with my own usual values, point out clear changes and trends, and say how many days had data. "
                + "Use only numbers from the sheet. This is not a medical diagnosis; suggest seeing a doctor when something is clearly abnormal.\n\n"
                + "Answer in " + language + ". First tell me what period the sheet covers, then ask what I would like to look at.";
    }
}
