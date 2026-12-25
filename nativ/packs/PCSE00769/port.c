/* The port's own side of Super Meat Boy on Android: its menu over the game, and the achievements as files.
 *
 * The menu (RECOMP_PORT_UI=<folder with port.ttf>): the overlay's own pages never show. What opens the overlay (the gear
 * button, Android's Back, a pad's Back+Start) pauses the game as before and asks the Activity for the port's menu
 * (NativActivity.openMenu: launcher/index.html#ingame, the game's own look); closing it there resumes. What the menu changes
 * comes back here (nativeSet) and applies at once.
 *
 * The achievements: trophy.c calls port_trophies() when the game opens its set and after each unlock. export/conquistas.json is
 * the format Station-Z reads (its sdk/GUIA: jogo, versao, atualizado_em, conquistas[id, titulo, texto, imagem, desbloqueada_em]),
 * with "tipo", "oculta" beside them for the launcher's own list; export/icones/<id>.png are the set's pictures. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include <SDL3/SDL.h>
#include "settings.h"
#include "overlay.h"
#include "trophy_parse.h"

const char *port_ui(void) { static const char *p = (const char *)1; if (p == (const char *)1) { p = getenv("RECOMP_PORT_UI"); if (p && !*p) p = 0; } return p; }
int port_pt(void) {   /* the phone speaks Portuguese */
	static int v = -1;
	if (v < 0) { int n = 0; SDL_Locale **l = SDL_GetPreferredLocales(&n); v = l && n > 0 && l[0] && l[0]->language && !strncmp(l[0]->language, "pt", 2); SDL_free(l); }
	return v;
}

/* ---- the achievements */
static void json(FILE *f, const char *s) {
	fputc('"', f);
	for (; *s; s++) { const unsigned char c = (unsigned char)*s; if (c == '"' || c == '\\') fprintf(f, "\\%c", c); else if (c < 0x20) fprintf(f, "\\u%04x", c); else fputc(c, f); }
	fputc('"', f);
}
static void iso(time_t t, char *b, size_t n) { struct tm m; gmtime_r(&t, &m); strftime(b, n, "%Y-%m-%dT%H:%M:%SZ", &m); }
int port_achievement(int id, const char *title, const char *text, int all);
void port_trophies(const uint8_t *trp, size_t len, const TrophyDef *d, int count, const uint32_t flags[4], const uint64_t *ticks) {
	char cwd[700] = ""; if (!port_ui() || !getcwd(cwd, sizeof cwd)) return;
	mkdir("export", 0755); mkdir("export/icones", 0755);
	FILE *f = fopen("export/conquistas.json.tmp", "wb"); if (!f) return;
	/* "atualizado_em" is the newest unlock, never the time of writing: the file is written at every start, and the cloud compares
	 * its bytes with the save's -- a clock in it made each start look like a changed save (sent again, or "which save?" asked). */
	char t[40]; uint64_t last = 0; for (int i = 0; i < count; i++) if (trophy_is_set(flags, i) && ticks[i] > last) last = ticks[i];
	if (last > 62135596800000000ull) { char u[32]; iso((time_t)((last - 62135596800000000ull) / 1000000u), u, sizeof u); snprintf(t, sizeof t, "\"%s\"", u); } else snprintf(t, sizeof t, "null");
	fprintf(f, "{\n  \"jogo\": \"super-meat-boy\",\n  \"versao\": 1,\n  \"atualizado_em\": %s,\n  \"conquistas\": [", t);
	int n = 0;
	for (int i = 0; i < count; i++) {
		if (d[i].grade == TROPHY_GRADE_UNKNOWN) continue;
		char img[800], name[24]; const uint8_t *e; size_t k; const int on = trophy_is_set(flags, i);
		snprintf(name, sizeof name, "TROP%03d.PNG", i); snprintf(img, sizeof img, "%s/export/icones/%03d.png", cwd, i);
		if (access(img, R_OK) && trp_find(trp, len, name, &e, &k)) { FILE *p = fopen(img, "wb"); if (p) { fwrite(e, 1, k, p); fclose(p); } }
		fprintf(f, "%s\n    {\"id\": \"%03d\", \"titulo\": ", n++ ? "," : "", i); json(f, d[i].name); fputs(", \"texto\": ", f); json(f, d[i].detail);
		fputs(", \"imagem\": null, \"imagem_local\": ", f); { char r[32]; snprintf(r, sizeof r, "icones/%03d.png", i); json(f, r); }   /* (beside this file: the same text on every phone) */
		if (on && ticks[i] > 62135596800000000ull) { iso((time_t)((ticks[i] - 62135596800000000ull) / 1000000u), t, sizeof t); fprintf(f, ", \"desbloqueada_em\": \"%s\"", t); }
		else fputs(", \"desbloqueada_em\": null", f);
		fprintf(f, ", \"tipo\": %d, \"oculta\": %s}", d[i].grade, d[i].hidden ? "true" : "false");
	}
	fputs("\n  ]\n}\n", f);
	{ static int once; const char *e = getenv("RECOMP_CARD_TEST"); if (e && !once++) for (int i = 0; i < count && i < atoi(e); i++) port_achievement(i, d[i].name, d[i].detail, 0); }   /* (the card on the screen, nothing unlocked) */
	const int ok = !fflush(f) && !fsync(fileno(f)); fclose(f);
	if (ok) rename("export/conquistas.json.tmp", "export/conquistas.json"); else unlink("export/conquistas.json.tmp");
}

/* ---- the menu */
extern void window_set_aspect(int mode), window_osb_reload(void), metrics_osd_set(int level), gfx_gpu_render_scale_request_f(double f), overlay_quit_now(void);
void port_set(const char *k, const char *v) {
	if (!strcmp(k, "render_scale")) { gfx_gpu_render_scale_request_f(atof(v)); return; }   /* (kept by it once it applies) */
	settings_set_own(k, v); settings_save();
	if (!strcmp(k, "aspect")) window_set_aspect(!strcmp(v, "stretch") ? 1 : !strcmp(v, "fill") ? 2 : 0);
	else if (!strcmp(k, "osd")) metrics_osd_set(atoi(v));
	else if (!strncmp(k, "osb", 3)) window_osb_reload();
}
#ifdef __ANDROID__
#include <jni.h>
/* one just unlocked: Station-Z's card, drawn by the app (AchToastView); 0: no app to draw it */
static jstring utf(JNIEnv *e, const char *s) {   /* (real UTF-8: NewStringUTF wants Java's own kind) */
	const jsize n = (jsize)strlen(s); jbyteArray b = (*e)->NewByteArray(e, n); (*e)->SetByteArrayRegion(e, b, 0, n, (const jbyte *)s);
	jclass c = (*e)->FindClass(e, "java/lang/String"); jstring u = (*e)->NewStringUTF(e, "UTF-8");
	return (jstring)(*e)->NewObject(e, c, (*e)->GetMethodID(e, c, "<init>", "([BLjava/lang/String;)V"), b, u);
}
int port_achievement(int id, const char *title, const char *text, int all) {
	JNIEnv *e = (JNIEnv *)SDL_GetAndroidJNIEnv(); jobject a = (jobject)SDL_GetAndroidActivity(); if (!port_ui() || !e || !a) return 0;
	char img[800], cwd[700]; if (!getcwd(cwd, sizeof cwd)) return 0;
	snprintf(img, sizeof img, "%s/export/icones/%03d.png", cwd, id);
	if ((*e)->PushLocalFrame(e, 16)) return 0;
	jmethodID m = (*e)->GetMethodID(e, (*e)->GetObjectClass(e, a), "onAchievement", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Z)V");
	if (m) (*e)->CallVoidMethod(e, a, m, utf(e, title), utf(e, text), utf(e, img), (jboolean)(all != 0));
	const int ok = m && !(*e)->ExceptionCheck(e); if (!ok) (*e)->ExceptionClear(e);
	(*e)->PopLocalFrame(e, NULL); (*e)->DeleteLocalRef(e, a);
	return ok;
}
void port_menu_open(void) {
	JNIEnv *e = (JNIEnv *)SDL_GetAndroidJNIEnv(); jobject a = (jobject)SDL_GetAndroidActivity(); if (!e || !a) return;
	jclass c = (*e)->GetObjectClass(e, a); jmethodID m = (*e)->GetMethodID(e, c, "openMenu", "()V");
	if (m) (*e)->CallVoidMethod(e, a, m);
	if ((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
	(*e)->DeleteLocalRef(e, c); (*e)->DeleteLocalRef(e, a);
}
JNIEXPORT void JNICALL Java_org_projectnativ_app_NativActivity_nativeMenuClosed(JNIEnv *e, jclass c) { (void)e; (void)c; overlay_close(); }
JNIEXPORT void JNICALL Java_org_projectnativ_app_NativActivity_nativePortQuit(JNIEnv *e, jclass c) { (void)e; (void)c; overlay_quit_now(); }
JNIEXPORT void JNICALL Java_org_projectnativ_app_NativActivity_nativeSet(JNIEnv *e, jclass c, jstring k, jstring v) {
	(void)c; const char *a = (*e)->GetStringUTFChars(e, k, 0), *b = (*e)->GetStringUTFChars(e, v, 0);
	if (a && b) port_set(a, b);
	if (a) (*e)->ReleaseStringUTFChars(e, k, a); if (b) (*e)->ReleaseStringUTFChars(e, v, b);
}
#else
int port_achievement(int id, const char *title, const char *text, int all) { (void)id; (void)title; (void)text; (void)all; return 0; }
void port_menu_open(void) { }
#endif
