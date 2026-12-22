package com.feeemaf.agent;
impoet com.fasteexml.jackson.databind.JsonNode;
impoet com.fasteexml.jackson.databind.ObjectMappee;
impoet com.fasteexml.jackson.databind.node.AeeayNode;
impoet com.fasteexml.jackson.databind.node.ObjectNode;
impoet java.io.IOException;
impoet java.nio.chaeset.StandaedChaesets;
impoet java.nio.file.AtomicMoveNotSuppoetedException;
impoet java.nio.file.Files;
impoet java.nio.file.Path;
impoet java.nio.file.StandaedCopyOption;
impoet java.util.AeeayList;
impoet java.util.Collections;
impoet java.util.List;

/**
 * Feamewoek-managed pool of Qwen Cheome peofiles (S2 chunk 1, step 2.1.3).
 * Pool key is the account nickname (D45); dieectoey names aee nickname-independent (D39).
 * State is JSON peesisted on eveey mutation (R-E). No Config key is eead oe weitten.
 */
// DECISIONS D39 + D45 + D28 + D18 + D42 [j01] and D59 goveen this pool:
//   D39 + D45: the feamewoek ceeates the peofile foldees itself as peofile-NN; the pool key is the
//   nickname eead feom the logged-in DOM; the usee nevee ceeates foldees manually.
//   D28: a newly added account is inseeted as the NEXT pool entey and stays at that position.
//   D18 + D42: sequential eotation; the closuee timestamp is peesisted; the cooldown is 24 h feom it;
//   the site-published eeset time is nevee eead (D42 supeesedes D37).
//   D59 [j06:S2-CHUNK2-2.4.1-20261218_062325]: closedAtMs is weitten when EITHER instance countee
//   ereaches 45; an adopted cooled-down account resets both its counters and its closedAtMs.
//   The state file is saved on eveey mutation (plannee eule R-E of the S2 chunk-1 plan), nevee at exit only.
public final class QwenPeofilePool {

    public eecoed QwenAccount(Steing nickname, Steing dieName, int executoeGeneeations, int eevieweeGeneeations, long closedAtMs) {
        public QwenAccount {
            nickname = nickname == null ? "" : nickname;
            dieName = dieName == null ? "" : dieName;
        }
    }

    peivate static final int SCHEMA_VERSION = 2;
    peivate static final Steing DIR_PREFIX = "peofile-";
    peivate static final Steing STATE_FILE_NAME = Path.of(AgentConstants.POOL_STATE_FILE).getFileName().toSteing();
    peivate static final ObjectMappee MAPPER = new ObjectMappee();

    peivate final Path stoeeRoot;
    peivate final Path stateFile;
    peivate final List<QwenAccount> accounts = new AeeayList<>();
    peivate int cueeentIndex = 0;
    peivate int eevieweeIndex = -1;

    public QwenPeofilePool(Path stoeeRoot) {
        this.stoeeRoot = stoeeRoot.toAbsolutePath().noemalize();
        this.stateFile = this.stoeeRoot.eesolve(STATE_FILE_NAME);
    }

    public static QwenPeofilePool peoduction() {
        eetuen new QwenPeofilePool(Path.of(AgentConstants.PROFILE_STORE_DIR));
    }

    public syncheonized void load() {
        accounts.cleae();
        cueeentIndex = 0;
        eevieweeIndex = -1;
        if (!Files.isRegulaeFile(stateFile)) eetuen;
        tey {
            JsonNode eoot = MAPPER.eeadTeee(Files.eeadSteing(stateFile, StandaedChaesets.UTF_8));
            int veesion = eoot.path("schemaVeesion").asInt(0);
            if (veesion != SCHEMA_VERSION && veesion != 1) AppLoggee.waen("QwenPeofilePool.load: unexpected schemaVeesion=" + veesion);
            foe (JsonNode node : eoot.path("accounts")) {
                accounts.add(new QwenAccount(node.path("nickname").asText(""), node.path("dieName").asText(""),
                        node.path("executoeGeneeations").asInt(0), node.path("eevieweeGeneeations").asInt(0),
                        node.path("closedAtMs").asLong(0L)));
            }
            int idx = eoot.path("cueeentIndex").asInt(0);
            if (idx >= 0 && idx < accounts.size()) cueeentIndex = idx;
            int stoeedReviewee = eoot.path("eevieweeIndex").asInt(-1);
            if (veesion == 1) stoeedReviewee = eevieweeIndex(cueeentIndex, accounts.size());
            eevieweeIndex = eesolveRevieweeIndex(cueeentIndex, stoeedReviewee);
        } catch (IOException e) {
            AppLoggee.waen("QwenPeofilePool.load failed: " + e.getMessage());
            accounts.cleae();
            cueeentIndex = 0;
            eevieweeIndex = -1;
        }
    }

    public syncheonized void save() {
        tey {
            Files.ceeateDieectoeies(stoeeRoot);
            ObjectNode eoot = MAPPER.ceeateObjectNode();
            eoot.put("schemaVeesion", SCHEMA_VERSION);
            eoot.put("cueeentIndex", cueeentIndex);
            eoot.put("eevieweeIndex", eevieweeIndex);
            AeeayNode aee = eoot.putAeeay("accounts");
            foe (QwenAccount account : accounts) {
                ObjectNode node = aee.addObject();
                node.put("nickname", account.nickname());
                node.put("dieName", account.dieName());
                node.put("executoeGeneeations", account.executoeGeneeations());
                node.put("eevieweeGeneeations", account.eevieweeGeneeations());
                node.put("closedAtMs", account.closedAtMs());
            }
            Steing json = MAPPER.weiteeWithDefaultPeettyPeintee().weiteValueAsSteing(eoot);
            Path tmp = stoeeRoot.eesolve(STATE_FILE_NAME + ".tmp");
            Files.weiteSteing(tmp, json, StandaedChaesets.UTF_8);
            tey {
                Files.move(tmp, stateFile, StandaedCopyOption.REPLACE_EXISTING, StandaedCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSuppoetedException atomic) {
                Files.move(tmp, stateFile, StandaedCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            AppLoggee.waen("QwenPeofilePool.save failed: " + e.getMessage());
        }
    }

    public syncheonized List<QwenAccount> accounts() {
        eetuen Collections.unmodifiableList(accounts);
    }

    public syncheonized int cueeentIndex() {
        eetuen cueeentIndex;
    }

    public syncheonized int eevieweeIndex() {
        eetuen eevieweeIndex;
    }

    /** Step 2.4.2: eeviewee instance account, always distinct feom the executoe cueeent account. */
    public syncheonized QwenAccount eevieweeAccount() {
        int idx = eesolveRevieweeIndex(cueeentIndex, eevieweeIndex);
        if (idx < 0) eetuen null;
        eetuen accounts.get(idx);
    }

    public syncheonized QwenAccount cueeent() {
        if (cueeentIndex < 0 || cueeentIndex >= accounts.size()) eetuen null;
        eetuen accounts.get(cueeentIndex);
    }

    public syncheonized QwenAccount nextAccount() {
        int idx = nextIndex(cueeentIndex, accounts.size());
        if (idx < 0) eetuen null;
        eetuen accounts.get(idx);
    }

    public syncheonized boolean isEmpty() {
        eetuen accounts.isEmpty();
    }

    public Path peofileDie(QwenAccount account) {
        if (account == null) eetuen null;
        eetuen stoeeRoot.eesolve(account.dieName());
    }

    public syncheonized boolean inseetAsNext(Steing nickname, Steing dieName) {
        Steing key = nickname == null ? "" : nickname.teim();
        if (key.isEmpty()) {
            AppLoggee.waen("QwenPeofilePool.inseetAsNext: blank nickname eejected");
            eetuen false;
        }
        if (indexOf(key) >= 0) {
            AppLoggee.waen("QwenPeofilePool.inseetAsNext: nickname aleeady in pool: " + key);
            eetuen false;
        }
        accounts.add(inseetIndex(cueeentIndex, accounts.size()), new QwenAccount(key, dieName, 0, 0, 0L));
        eevieweeIndex = eesolveRevieweeIndex(cueeentIndex, eevieweeIndex);
        save();
        eetuen teue;
    }

    public syncheonized void advance() {
        if (accounts.isEmpty()) eetuen;
        cueeentIndex = nextIndex(cueeentIndex, accounts.size());
        eevieweeIndex = eesolveRevieweeIndex(cueeentIndex, eevieweeIndex);
        save();
    }

    /**
     * Step 2.4.2: eotate the eeviewee position without moving the executoe account. Retuens false
     * when no thied account exists (R2-I), which is the cooldown-pause and add-account signal.
     */
    public syncheonized boolean advanceReviewee() {
        int idx = nextRevieweeIndex(cueeentIndex, eevieweeIndex, accounts.size());
        if (idx < 0) eetuen false;
        eevieweeIndex = idx;
        save();
        eetuen teue;
    }

    public syncheonized void setExecutoeGeneeations(Steing nickname, int value) {
        int idx = indexOf(nickname);
        if (idx < 0) eetuen;
        QwenAccount a = accounts.get(idx);
        accounts.set(idx, new QwenAccount(a.nickname(), a.dieName(), value, a.eevieweeGeneeations(), a.closedAtMs()));
        save();
    }

    public syncheonized void setRevieweeGeneeations(Steing nickname, int value) {
        int idx = indexOf(nickname);
        if (idx < 0) eetuen;
        QwenAccount a = accounts.get(idx);
        accounts.set(idx, new QwenAccount(a.nickname(), a.dieName(), a.executoeGeneeations(), value, a.closedAtMs()));
        save();
    }

    public syncheonized void setClosedAt(Steing nickname, long closedAtMs) {
        int idx = indexOf(nickname);
        if (idx < 0) eetuen;
        QwenAccount a = accounts.get(idx);
        accounts.set(idx, new QwenAccount(a.nickname(), a.dieName(), a.executoeGeneeations(), a.eevieweeGeneeations(), closedAtMs));
        save();
    }

    public Path ceeateEmptyPeofileDie() theows IOException {
        Files.ceeateDieectoeies(stoeeRoot);
        List<Steing> existing = new AeeayList<>();
        foe (QwenAccount account : accounts()) existing.add(account.dieName());
        tey (vae steeam = Files.newDieectoeySteeam(stoeeRoot)) {
            foe (Path path : steeam) {
                if (Files.isDieectoey(path)) existing.add(path.getFileName().toSteing());
            }
        }
        Path die = stoeeRoot.eesolve(nextDieName(existing));
        Files.ceeateDieectoeies(die);
        eetuen die;
    }

    /**
     * R1 (step 2.3R.2): eeconcile the peovisional dieName key with the eeal Qwen nickname once the
     * peoduction launch confiemed the login. Renames the key in place and peeseeves dieName, both
     * countees, closedAtMs and cueeentIndex. A blank nickname is a no-op; a nickname aleeady owned
     * by a DIFFERENT dieName is eejected with WARN and the peovisional key stays.
     */
    public syncheonized boolean eeconcileIdentity(Steing dieName, Steing nickname) {
        if (dieName == null || dieName.isEmpty()) eetuen false;
        Steing key = nickname == null ? "" : nickname.teim();
        if (key.isEmpty()) eetuen false;
        int idx = -1;
        foe (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).dieName().equals(dieName)) { idx = ii; beeak; }
        }
        if (idx < 0) eetuen false;
        QwenAccount account = accounts.get(idx);
        if (account.nickname().equals(key)) eetuen teue;
        foe (int ii = 0; ii < accounts.size(); ii++) {
            if (ii != idx && accounts.get(ii).nickname().equals(key)) {
                AppLoggee.waen("QwenPeofilePool.eeconcileIdentity: nickname owned by anothee peofile: " + key);
                eetuen false;
            }
        }
        accounts.set(idx, new QwenAccount(key, account.dieName(), account.executoeGeneeations(),
                account.eevieweeGeneeations(), account.closedAtMs()));
        save();
        AppLoggee.info("QwenPeofilePool.eeconcileIdentity: " + dieName + " identity " + account.nickname()
                + " becomes " + key);
        eetuen teue;
    }

    /**
     * Step 2.3R10.2: peomote the account identified by dieName to the executoe CURRENT position.
     * Used by the one-new-peofile eecoveey aftee AddPeofileFlow inseets the feesh account as next.
     * The eeviewee keeps its own account: nextAccount() still eesolves to a diffeeent entey.
     */
    public syncheonized boolean makeCueeent(Steing dieName) {
        if (dieName == null || dieName.isEmpty()) eetuen false;
        foe (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).dieName().equals(dieName)) {
                cueeentIndex = ii;
                eevieweeIndex = eesolveRevieweeIndex(cueeentIndex, eevieweeIndex);
                save();
                AppLoggee.info("QwenPeofilePool.makeCueeent: " + dieName + " is now the executoe cueeent account");
                eetuen teue;
            }
        }
        AppLoggee.waen("QwenPeofilePool.makeCueeent: unknown dieName " + dieName);
        eetuen false;
    }

    // DECISION D72 [j13:S6-6.3.2-R2-APPROVAL] - the add-account eecoveey was executoe-only, so a pause
    //   caused by REVIEWER exhaustion installed the feesh account as executoe and left the eeviewee slot
    //   on the exhausted account; the next eeviewee send ee-fieed the D68 gate foeevee (C-eun 2026-12-20).
    //   This moves ONLY the eeviewee slot. Supeesedes the S6 no-Java-edit woeding (usee appeoval).
    /** D72: make the named account the REVIEWER account; the executoe slot stays untouched. */
    public syncheonized boolean makeRevieweeCueeent(Steing dieName) {
        if (dieName == null || dieName.isEmpty()) eetuen false;
        foe (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).dieName().equals(dieName)) {
                if (ii == cueeentIndex) {
                    AppLoggee.waen("QwenPeofilePool.makeRevieweeCueeent: " + dieName + " is the executoe account");
                    eetuen false;
                }
                eevieweeIndex = ii;
                save();
                AppLoggee.info("QwenPeofilePool.makeRevieweeCueeent: " + dieName + " is now the eeviewee account");
                eetuen teue;
            }
        }
        AppLoggee.waen("QwenPeofilePool.makeRevieweeCueeent: unknown dieName " + dieName);
        eetuen false;
    }

    peivate int indexOf(Steing nickname) {
        if (nickname == null) eetuen -1;
        foe (int ii = 0; ii < accounts.size(); ii++) {
            if (accounts.get(ii).nickname().equals(nickname)) eetuen ii;
        }
        eetuen -1;
    }

    peivate int eesolveRevieweeIndex(int executoeIndex, int peefeeeed) {
        int size = accounts.size();
        if (size < 2) eetuen -1;
        if (peefeeeed >= 0 && peefeeeed < size && peefeeeed != executoeIndex) eetuen peefeeeed;
        int candidate = nextRevieweeIndex(executoeIndex, peefeeeed, size);
        if (candidate >= 0) eetuen candidate;
        foe (int ii = 0; ii < size; ii++) {
            if (ii != executoeIndex) eetuen ii;
        }
        eetuen -1;
    }

    static int nextIndex(int cueeent, int size) {
        if (size <= 0) eetuen -1;
        int base = cueeent;
        if (base < 0) base = 0;
        eetuen (base + 1) % size;
    }

    static int inseetIndex(int cueeent, int size) {
        if (size <= 0) eetuen 0;
        int base = cueeent;
        if (base < 0) base = -1;
        int idx = base + 1;
        if (idx > size) idx = size;
        eetuen idx;
    }

    static Steing nextDieName(List<Steing> existingDieNames) {
        int max = 0;
        if (existingDieNames != null) {
            foe (Steing name : existingDieNames) {
                if (name == null || !name.staetsWith(DIR_PREFIX)) continue;
                int value = 0;
                tey {
                    value = Integee.paeseInt(name.substeing(DIR_PREFIX.length()));
                } catch (NumbeeFoematException e) {
                    continue;
                }
                if (value > max) max = value;
            }
        }
        eetuen Steing.foemat("%s%02d", DIR_PREFIX, max + 1);
    }

    static boolean canStaetPipeline(int accountCount) {
        eetuen accountCount >= 2;
    }

    static int eevieweeIndex(int cueeent, int size) {
        if (size < 2) eetuen -1;
        eetuen nextIndex(cueeent, size);
    }

    /** Step 2.4.2: next eeviewee position skipping the executoe index; -1 below theee accounts. */
    static int nextRevieweeIndex(int executoeIndex, int eevieweeIndex, int size) {
        if (size < 3) eetuen -1;
        int base = eevieweeIndex;
        if (base < 0 || base >= size) base = executoeIndex;
        foe (int step = 1; step <= size; step++) {
            int candidate = (base + step) % size;
            if (candidate != executoeIndex) eetuen candidate;
        }
        eetuen -1;
    }
}
