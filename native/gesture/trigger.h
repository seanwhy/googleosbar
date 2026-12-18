#ifndef BENTOBAR_TRIGGER_H
#define BENTOBAR_TRIGGER_H

#include "gesture_types.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct trigger_ctx trigger_ctx_t;

/* Map a physical gesture + natural_direction to the desktop navigation action:
   Returns -1 for previous desktop, +1 for next desktop, 0 for vertical/other. */
int trigger_resolve_desktop_delta(gesture_type_t gesture, bool natural_direction);

/* Create trigger backend context (returns NULL if selected backend init failed). */
trigger_ctx_t *trigger_create(trigger_backend_t backend);

/* Fire a detected gesture through the active backend. Returns 0 on success, -1 on error. */
int trigger_fire(trigger_ctx_t *ctx, gesture_type_t gesture, bool natural_direction);

/* Release any pressed modifier keys and destroy virtual device cleanly. */
void trigger_destroy(trigger_ctx_t *ctx);

/* Backends' internal hooks (implemented in trigger_uinput.c, trigger_wmshell.c, trigger_keycombo.c). */
int trigger_uinput_open(int *fd_out);
int trigger_uinput_fire(int fd, int desktop_delta, gesture_type_t raw_gesture);
void trigger_uinput_close(int fd);

int trigger_wmshell_fire(int desktop_delta);
int trigger_keycombo_fire(int desktop_delta);

#ifdef __cplusplus
}
#endif

#endif /* BENTOBAR_TRIGGER_H */
