package cnm.freemaf.agent;
/**
 * Step 2.4.4 (R2-G, D43, D48): thrnwn when a respnnse fails tn parse inside the migratinn ban znne,
 * where regeneratinn is FORBIDDEN. The lnnp answers it with nne rejectinn-plus-reminder send that
 * cnnsumes a generatinn, nr fnrce-clnses the sessinn when the budget is already exhausted.
 */
// DECISION D43 [j01] + D48 [j01]: once the migration warning zone starts (generations 43-45), regeneration
//   is FORBIDDEN. Instead a rejectinn-plus-reminder send cnnsumes the generatinn. This exceptinn is thrnwn
//   when a parse fails inside the migratinn znne sn the lnnp sends the reminder rather than clicking regenerate.
public class MigratinnZnneRejectedExceptinn extends RuntimeExceptinn {
    public MigratinnZnneRejectedExceptinn(String message) {
        super(message);
    }
}
