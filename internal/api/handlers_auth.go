package api

import (
	"errors"
	"log/slog"
	"net/http"
	"strconv"
	"strings"

	"vega/internal/auth"
	"vega/internal/model"
	"vega/internal/store"
)

func (s *Server) handleAuthStatus(w http.ResponseWriter, r *http.Request) {
	n, err := s.db.CountUsers(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取账号信息")
		return
	}
	resp := model.AuthStatus{SetupRequired: n == 0}
	if n > 0 {
		if u, ok := s.currentUser(r); ok {
			resp.Authenticated = true
			resp.User = &u
		}
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleSetup(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Username    string `json:"username"`
		Password    string `json:"password"`
		DisplayName string `json:"display_name"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	in.Username = strings.TrimSpace(in.Username)
	if strings.TrimSpace(in.DisplayName) == "" {
		in.DisplayName = in.Username
	}
	user, token, expires, err := s.auth.Setup(r.Context(), in.Username, in.Password, in.DisplayName, r.UserAgent(), s.clientIP(r))
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrSetupDone):
			writeError(w, http.StatusConflict, err.Error())
		case errors.Is(err, auth.ErrWeakPassword), errors.Is(err, auth.ErrBadUsername), errors.Is(err, auth.ErrBadName):
			writeError(w, http.StatusBadRequest, err.Error())
		default:
			slog.Error("setup failed", "error", err)
			writeError(w, http.StatusInternalServerError, "创建管理员失败")
		}
		return
	}
	s.setSessionCookie(w, r, token, expires)
	writeJSON(w, http.StatusCreated, map[string]any{"user": user})
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	in.Username = strings.TrimSpace(in.Username)
	key := s.clientIP(r) + "|" + strings.ToLower(in.Username)
	if ok, wait := s.limiter.Allow(key); !ok {
		secs := int(wait.Seconds()) + 1
		w.Header().Set("Retry-After", strconv.Itoa(secs))
		writeError(w, http.StatusTooManyRequests, "登录尝试过于频繁，请在 "+strconv.Itoa((secs+59)/60)+" 分钟后重试")
		return
	}
	user, token, expires, err := s.auth.Login(r.Context(), in.Username, in.Password, r.UserAgent(), s.clientIP(r))
	if err != nil {
		if errors.Is(err, auth.ErrInvalidCredentials) {
			s.limiter.Fail(key)
			writeError(w, http.StatusUnauthorized, "用户名或密码错误")
			return
		}
		slog.Error("login failed", "error", err)
		writeError(w, http.StatusInternalServerError, "登录失败，请稍后重试")
		return
	}
	s.limiter.Reset(key)
	s.setSessionCookie(w, r, token, expires)
	writeJSON(w, http.StatusOK, map[string]any{"user": user})
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	_ = s.auth.Logout(r.Context(), s.cookieToken(r))
	s.clearSessionCookie(w, r)
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request, u model.User) {
	stats, err := s.db.UserStats(r.Context(), u.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取账号信息")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": u, "stats": stats})
}

func (s *Server) handleChangePassword(w http.ResponseWriter, r *http.Request, u model.User) {
	var in struct {
		CurrentPassword string `json:"current_password"`
		NewPassword     string `json:"new_password"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	err := s.auth.ChangePassword(r.Context(), u.ID, s.cookieToken(r), in.CurrentPassword, in.NewPassword)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrWeakPassword):
			writeError(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrInvalidCredentials):
			writeError(w, http.StatusUnauthorized, "当前密码不正确")
		default:
			slog.Error("change password", "error", err)
			writeError(w, http.StatusInternalServerError, "修改密码失败")
		}
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleListUsers(w http.ResponseWriter, r *http.Request, _ model.User) {
	users, err := s.db.ListUsers(r.Context())
	if err != nil {
		writeError(w, http.StatusInternalServerError, "无法读取成员列表")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"users": users})
}

func (s *Server) handleCreateUser(w http.ResponseWriter, r *http.Request, _ model.User) {
	var in struct {
		Username    string `json:"username"`
		Password    string `json:"password"`
		DisplayName string `json:"display_name"`
		Role        string `json:"role"`
	}
	if err := decodeJSON(w, r, &in); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	in.Username = strings.TrimSpace(in.Username)
	if strings.TrimSpace(in.DisplayName) == "" {
		in.DisplayName = in.Username
	}
	user, err := s.auth.CreateUser(r.Context(), in.Username, in.Password, in.DisplayName, in.Role)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrWeakPassword), errors.Is(err, auth.ErrBadUsername), errors.Is(err, auth.ErrBadName):
			writeError(w, http.StatusBadRequest, err.Error())
		case err.Error() == "用户名已存在":
			writeError(w, http.StatusConflict, err.Error())
		default:
			slog.Error("create user", "error", err)
			writeError(w, http.StatusInternalServerError, "创建成员失败")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"user": user})
}

func (s *Server) handleDeleteUser(w http.ResponseWriter, r *http.Request, u model.User) {
	id, ok := parseID(r, "id")
	if !ok {
		writeError(w, http.StatusBadRequest, "无效的成员")
		return
	}
	if id == u.ID {
		writeError(w, http.StatusBadRequest, "不能删除当前登录的账号")
		return
	}
	target, _, err := s.db.GetUserByID(r.Context(), id)
	if err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "成员不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "删除成员失败")
		return
	}
	if target.Role == "admin" {
		n, err := s.db.CountAdmins(r.Context())
		if err != nil {
			writeError(w, http.StatusInternalServerError, "删除成员失败")
			return
		}
		if n <= 1 {
			writeError(w, http.StatusBadRequest, "至少保留一个管理员")
			return
		}
	}
	if err := s.db.DeleteUser(r.Context(), id); err != nil {
		if store.IsNotFound(err) {
			writeError(w, http.StatusNotFound, "成员不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "删除成员失败")
		return
	}
	w.WriteHeader(http.StatusNoContent)
}
